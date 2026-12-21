package com.tixrush.tixrush_backend.identity.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import com.tixrush.tixrush_backend.identity.application.AccessTokenIssuer.IssuedAccessToken;
import com.tixrush.tixrush_backend.identity.domain.EmailAddress;
import com.tixrush.tixrush_backend.identity.domain.Role;
import com.tixrush.tixrush_backend.identity.domain.User;
import com.tixrush.tixrush_backend.shared.security.JwtProperties;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.util.ReflectionTestUtils;

/** Claims, header and lifetime of issued tokens, with a fixed clock and a random key (no Spring context). */
class AccessTokenIssuerTest {

    private static final Instant NOW = Instant.parse("2026-12-20T10:15:30.987654Z");

    private final SecretKey key = randomKey();
    private final AccessTokenIssuer issuer = new AccessTokenIssuer(
            NimbusJwtEncoder.withSecretKey(key).algorithm(MacAlgorithm.HS256).build(),
            Clock.fixed(NOW, ZoneOffset.UTC), new JwtProperties("unused-here", Duration.ofMinutes(60)));

    private static SecretKey randomKey() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return new SecretKeySpec(bytes, "HmacSHA256");
    }

    private static User persistedUser(long id, Role role) {
        User user = new User(EmailAddress.of("alice@example.com"), "{bcrypt}$2a$10$x", "Alice", role,
                Instant.parse("2026-01-01T00:00:00Z"));
        ReflectionTestUtils.setField(user, "id", id);
        return user;
    }

    private Jwt verify(String token) {
        // Signature check only (expiry/clock rules are covered in JwtDecoderValidationTest).
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        decoder.setJwtValidator(jwt -> org.springframework.security.oauth2.core.OAuth2TokenValidatorResult.success());
        return decoder.decode(token);
    }

    @Test
    void tokenCarriesExactlySubRoleIatExpSignedWithHs256() {
        IssuedAccessToken issued = issuer.issueFor(persistedUser(42L, Role.ORGANISER));

        Jwt jwt = verify(issued.value());
        assertThat(jwt.getHeaders()).containsEntry("alg", "HS256");
        assertThat(jwt.getClaims()).containsOnlyKeys("sub", "role", "iat", "exp");
        assertThat(jwt.getSubject()).isEqualTo("42");
        assertThat(jwt.getClaimAsString("role")).isEqualTo("ORGANISER");
        assertThat(jwt.getIssuedAt()).isEqualTo(Instant.parse("2026-12-20T10:15:30Z"));
        assertThat(jwt.getExpiresAt()).isEqualTo(Instant.parse("2026-12-20T11:15:30Z"));
        assertThat(issued.expiresAt()).isEqualTo(jwt.getExpiresAt());
    }

    @Test
    void roleClaimIsTheUsersStoredRole() {
        for (Role role : Role.values()) {
            assertThat(verify(issuer.issueFor(persistedUser(7L, role)).value()).getClaimAsString("role"))
                    .isEqualTo(role.name());
        }
    }

    @Test
    void tokenPayloadContainsNoPersonalOrSecretData() {
        String payload = new String(Base64.getUrlDecoder().decode(
                issuer.issueFor(persistedUser(42L, Role.CUSTOMER)).value().split("\\.")[1]), StandardCharsets.UTF_8);

        assertThat(payload).doesNotContain("alice").doesNotContain("Alice").doesNotContain("bcrypt")
                .doesNotContain("ACTIVE");
    }

    @Test
    void unsavedUsersGetNoToken() {
        User unsaved = new User(EmailAddress.of("a@x.test"), "{bcrypt}h", "A", Role.CUSTOMER, NOW);
        assertThatIllegalArgumentException().isThrownBy(() -> issuer.issueFor(unsaved));
    }

    @Test
    void toStringHidesTheToken() {
        IssuedAccessToken issued = issuer.issueFor(persistedUser(42L, Role.CUSTOMER));
        assertThat(issued.toString()).doesNotContain(issued.value()).contains("<hidden>");
    }
}
