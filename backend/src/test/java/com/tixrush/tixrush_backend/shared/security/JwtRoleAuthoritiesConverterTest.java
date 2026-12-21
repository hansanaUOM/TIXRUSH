package com.tixrush.tixrush_backend.shared.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import com.tixrush.tixrush_backend.identity.domain.Role;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

/** Unit tests of the {@code role} claim → authority mapping, alone and inside the configured Spring converter. */
class JwtRoleAuthoritiesConverterTest {

    private final JwtRoleAuthoritiesConverter converter = new JwtRoleAuthoritiesConverter();

    private static Jwt jwt(Map<String, Object> extraClaims) {
        Jwt.Builder builder = Jwt.withTokenValue("test-only-token").header("alg", "HS256").subject("42");
        extraClaims.forEach(builder::claim);
        return builder.build();
    }

    private static List<String> names(Collection<? extends GrantedAuthority> authorities) {
        return authorities.stream().map(GrantedAuthority::getAuthority).toList();
    }

    @ParameterizedTest
    @CsvSource({"CUSTOMER, ROLE_CUSTOMER", "ORGANISER, ROLE_ORGANISER", "ADMIN, ROLE_ADMIN"})
    void eachIssuedRoleMapsToExactlyItsRoleAuthority(String role, String expectedAuthority) {
        assertThat(names(converter.convert(jwt(Map.of("role", role))))).containsExactly(expectedAuthority);
    }

    @Test
    void missingRoleClaimGrantsNoAuthority() {
        assertThat(converter.convert(jwt(Map.of()))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "admin", "Admin", " ADMIN", "ADMIN ", "ROLE_ADMIN", "SUPERUSER", "ADMIN,ORGANISER",
            "FACTOR_BEARER"})
    void unsupportedRoleValuesGrantNoAuthority(String role) {
        assertThat(converter.convert(jwt(Map.of("role", role)))).as(role).isEmpty();
    }

    @Test
    void nonStringRoleClaimsGrantNoAuthority() {
        assertThat(converter.convert(jwt(Map.of("role", List.of("ADMIN"))))).isEmpty();
        assertThat(converter.convert(jwt(Map.of("role", Map.of("name", "ADMIN"))))).isEmpty();
        assertThat(converter.convert(jwt(Map.of("role", 1)))).isEmpty();
        assertThat(converter.convert(jwt(Map.of("role", true)))).isEmpty();
    }

    @Test
    void otherAuthorityClaimsAreIgnored() {
        // Spring's default converter would turn scope/scp into SCOPE_* authorities; TixRush uses only "role".
        Jwt token = jwt(Map.of("role", "CUSTOMER", "scope", "admin write", "scp", List.of("admin"),
                "roles", List.of("ADMIN"), "authorities", List.of("ROLE_ADMIN")));
        assertThat(names(converter.convert(token))).containsExactly("ROLE_CUSTOMER");
    }

    @Test
    void knownRolesAreExactlyTheIdentityModuleRoles() {
        // shared cannot depend on identity (D-03), so the list is repeated; this keeps the copies in sync.
        assertThat(JwtRoleAuthoritiesConverter.KNOWN_ROLES)
                .containsExactlyInAnyOrderElementsOf(Arrays.stream(Role.values()).map(Role::name).toList());
    }

    @Test
    void configuredSpringConverterKeepsFactorBearerAndUsesSubAsPrincipalName() {
        AbstractAuthenticationToken authentication = SecurityConfiguration.jwtAuthenticationConverter()
                .convert(jwt(Map.of("role", "ORGANISER")));

        assertThat(names(authentication.getAuthorities()))
                .containsExactlyInAnyOrder("FACTOR_BEARER", "ROLE_ORGANISER");
        assertThat(authentication.getName()).isEqualTo("42");
    }

    @Test
    void configuredSpringConverterWithoutAValidRoleGrantsOnlyTheBearerFactor() {
        AbstractAuthenticationToken authentication = SecurityConfiguration.jwtAuthenticationConverter()
                .convert(jwt(Map.of("role", "SUPERUSER", "scope", "admin")));

        assertThat(names(authentication.getAuthorities())).containsExactly("FACTOR_BEARER");
    }
}
