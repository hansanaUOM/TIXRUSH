package com.tixrush.tixrush_backend.shared.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/** Unit tests of {@link CurrentUser}: the id comes only from an authenticated bearer token's {@code sub}. */
class CurrentUserTest {

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private static void authenticate(Authentication authentication) {
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    private static Jwt jwt(String subject) {
        return Jwt.withTokenValue("test-only-token").header("alg", "HS256").subject(subject)
                .claim("role", "CUSTOMER").build();
    }

    private static JwtAuthenticationToken bearer(String subject) {
        return new JwtAuthenticationToken(jwt(subject), AuthorityUtils.createAuthorityList("ROLE_CUSTOMER"));
    }

    @Test
    void returnsTheSubjectOfATokenAuthenticatedByTheConfiguredConverter() {
        authenticate(SecurityConfiguration.jwtAuthenticationConverter().convert(jwt("42")));

        assertThat(CurrentUser.id()).isEqualTo(42L);
    }

    @Test
    void worksForLargeIds() {
        authenticate(bearer("9007199254740993"));
        assertThat(CurrentUser.id()).isEqualTo(9007199254740993L);
    }

    @Test
    void noAuthenticationIsRejected() {
        assertThatThrownBy(CurrentUser::id).isInstanceOf(AuthenticationCredentialsNotFoundException.class);
    }

    @Test
    void anonymousAuthenticationIsRejected() {
        authenticate(new AnonymousAuthenticationToken("key", "anonymousUser",
                AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS")));
        assertThatThrownBy(CurrentUser::id).isInstanceOf(AuthenticationCredentialsNotFoundException.class);
    }

    @Test
    void otherAuthenticationTypesAreRejectedEvenIfTheNameLooksLikeAnId() {
        authenticate(UsernamePasswordAuthenticationToken.authenticated("42", null, List.of()));
        assertThatThrownBy(CurrentUser::id).isInstanceOf(AuthenticationCredentialsNotFoundException.class);
    }

    @Test
    void unauthenticatedBearerTokenIsRejected() {
        JwtAuthenticationToken token = bearer("42");
        token.setAuthenticated(false);
        authenticate(token);
        assertThatThrownBy(CurrentUser::id).isInstanceOf(AuthenticationCredentialsNotFoundException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "0", "-1", "1.5", "42 ", "99999999999999999999"})
    void subjectsThatAreNotAPositiveIdAreRejected(String subject) {
        authenticate(bearer(subject));
        assertThatThrownBy(CurrentUser::id).as(subject)
                .isInstanceOf(AuthenticationCredentialsNotFoundException.class);
    }
}
