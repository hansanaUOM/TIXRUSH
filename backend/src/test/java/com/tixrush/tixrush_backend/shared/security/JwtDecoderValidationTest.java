package com.tixrush.tixrush_backend.shared.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/**
 * The decoder's rules ({@link JwtConfiguration#decoder}) with a controlled {@link Clock}: signature, algorithm,
 * required claims, expiry with Spring's default 60 s skew, malformed input. Keys are random per run.
 */
class JwtDecoderValidationTest {

    private static final Instant ISSUED = Instant.parse("2026-12-20T10:00:00Z");
    private static final Instant EXPIRES = ISSUED.plusSeconds(3600);

    private final SecretKey key = randomKey();

    private static SecretKey randomKey() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return new SecretKeySpec(bytes, "HmacSHA256");
    }

    private static JwtDecoder decoderAt(SecretKey key, Instant now) {
        return JwtConfiguration.decoder(key, Clock.fixed(now, ZoneOffset.UTC));
    }

    private static String sign(SecretKey key, MacAlgorithm algorithm, JwtClaimsSet claims) {
        return NimbusJwtEncoder.withSecretKey(key).algorithm(algorithm).build()
                .encode(JwtEncoderParameters.from(JwsHeader.with(algorithm).build(), claims)).getTokenValue();
    }

    private static JwtClaimsSet.Builder validClaims() {
        return JwtClaimsSet.builder().subject("42").claim("role", "CUSTOMER").issuedAt(ISSUED).expiresAt(EXPIRES);
    }

    private String validToken() {
        return sign(key, MacAlgorithm.HS256, validClaims().build());
    }

    @Test
    void acceptsAValidTokenAndExposesItsClaims() {
        Jwt jwt = decoderAt(key, ISSUED.plusSeconds(60)).decode(validToken());

        assertThat(jwt.getSubject()).isEqualTo("42");
        assertThat(jwt.getClaimAsString("role")).isEqualTo("CUSTOMER");
        assertThat(jwt.getIssuedAt()).isEqualTo(ISSUED);
        assertThat(jwt.getExpiresAt()).isEqualTo(EXPIRES);
        assertThat(jwt.getHeaders()).containsEntry("alg", "HS256");
    }

    @Test
    void enforcesExpiryWithSixtySecondsSkew() {
        String token = validToken();

        assertThat(decoderAt(key, EXPIRES.plusSeconds(59)).decode(token).getSubject()).isEqualTo("42");
        assertThatThrownBy(() -> decoderAt(key, EXPIRES.plusSeconds(61)).decode(token))
                .isInstanceOf(JwtException.class).hasMessageContaining("expired");
    }

    @Test
    void rejectsATokenSignedWithAnotherKey() {
        String foreign = sign(randomKey(), MacAlgorithm.HS256, validClaims().build());

        assertThatThrownBy(() -> decoderAt(key, ISSUED).decode(foreign)).isInstanceOf(JwtException.class);
    }

    @Test
    void rejectsATamperedPayload() {
        String[] parts = validToken().split("\\.");
        String forgedPayload = Base64.getUrlEncoder().withoutPadding().encodeToString(
                ("{\"sub\":\"1\",\"role\":\"ADMIN\",\"iat\":" + ISSUED.getEpochSecond() + ",\"exp\":"
                        + EXPIRES.getEpochSecond() + "}").getBytes(StandardCharsets.UTF_8));
        String tampered = parts[0] + "." + forgedPayload + "." + parts[2];

        assertThatThrownBy(() -> decoderAt(key, ISSUED).decode(tampered)).isInstanceOf(JwtException.class);
    }

    @Test
    void rejectsOtherAlgorithmsIncludingNone() {
        byte[] longer = new byte[64];
        new SecureRandom().nextBytes(longer);
        SecretKey hs512Key = new SecretKeySpec(longer, "HmacSHA512");
        String hs512 = sign(hs512Key, MacAlgorithm.HS512, validClaims().build());
        assertThatThrownBy(() -> decoderAt(hs512Key, ISSUED).decode(hs512)).isInstanceOf(JwtException.class);

        String[] parts = validToken().split("\\.");
        String none = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"alg\":\"none\"}".getBytes(StandardCharsets.UTF_8)) + "." + parts[1] + ".";
        assertThatThrownBy(() -> decoderAt(key, ISSUED).decode(none)).isInstanceOf(JwtException.class);
    }

    @Test
    void requiresExpAndSub() {
        String noExp = sign(key, MacAlgorithm.HS256,
                JwtClaimsSet.builder().subject("42").claim("role", "CUSTOMER").issuedAt(ISSUED).build());
        String noSub = sign(key, MacAlgorithm.HS256,
                JwtClaimsSet.builder().claim("role", "CUSTOMER").issuedAt(ISSUED).expiresAt(EXPIRES).build());

        assertThatThrownBy(() -> decoderAt(key, ISSUED).decode(noExp)).isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> decoderAt(key, ISSUED).decode(noSub)).isInstanceOf(JwtException.class);
    }

    @Test
    void rejectsMalformedTokens() {
        JwtDecoder decoder = decoderAt(key, ISSUED);
        for (String malformed : new String[] {"not-a-jwt", "a.b.c", "", "eyJhbGciOiJIUzI1NiJ9..", "....."}) {
            assertThatThrownBy(() -> decoder.decode(malformed)).as(malformed).isInstanceOf(JwtException.class);
        }
    }
}
