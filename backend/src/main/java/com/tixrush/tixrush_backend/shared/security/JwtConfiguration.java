package com.tixrush.tixrush_backend.shared.security;

import java.time.Clock;
import java.util.Base64;
import java.util.List;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import com.tixrush.tixrush_backend.shared.config.SharedKernelConfiguration;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/**
 * Signing and verification of the API's access tokens (decision D-06): HS256 with one shared secret.
 *
 * <ul>
 *   <li><b>Key:</b> {@code JWT_SECRET} is base64 (standard alphabet) and must decode to at least
 *       {@value #MIN_SECRET_BYTES} bytes (256 bits, the HS256 minimum). Missing, blank, non-base64 or short values stop
 *       startup with a message that names the variable but never shows the value.</li>
 *   <li><b>Encoder</b> ({@link JwtEncoder}): used by {@code identity} to issue tokens.</li>
 *   <li><b>Decoder</b> ({@link JwtDecoder}): used by the resource-server filter to authenticate requests. It accepts only
 *       HS256 (so {@code alg: none} or other algorithms fail), verifies the signature, and requires {@code exp} and
 *       {@code sub}. Expiry is checked against the application's UTC {@link Clock}, with Spring's default 60 s
 *       clock-skew allowance.</li>
 * </ul>
 *
 * Lives in {@code shared.security} because both the security filter chain (verification) and {@code identity}
 * (issuance) need the same key, and {@code shared} must not depend on a business module (D-03).
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(JwtProperties.class)
@Import(SharedKernelConfiguration.class) // the UTC Clock used for expiry checks (also loaded in MVC slice tests)
public class JwtConfiguration {

    static final int MIN_SECRET_BYTES = 32;
    static final MacAlgorithm ALGORITHM = MacAlgorithm.HS256;

    static final String GENERATE_HINT = "Generate one in PowerShell with: "
            + "$b = New-Object byte[] 32; [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); [Convert]::ToBase64String($b)";

    @Bean
    SecretKey jwtSigningKey(JwtProperties properties) {
        return signingKey(properties.secret());
    }

    @Bean
    JwtEncoder jwtEncoder(SecretKey jwtSigningKey) {
        return NimbusJwtEncoder.withSecretKey(jwtSigningKey).algorithm(ALGORITHM).build();
    }

    @Bean
    JwtDecoder jwtDecoder(SecretKey jwtSigningKey, Clock clock) {
        return decoder(jwtSigningKey, clock);
    }

    /** Builds the HS256 key from the configured base64 secret, or fails with a safe, actionable message. */
    static SecretKey signingKey(String secret) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException("JWT signing key is not configured: set JWT_SECRET in backend/.env or the "
                    + "environment (base64, at least " + MIN_SECRET_BYTES + " random bytes). " + GENERATE_HINT);
        }
        byte[] key;
        try {
            key = Base64.getDecoder().decode(secret.strip());
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("JWT_SECRET is not valid base64. " + GENERATE_HINT);
        }
        if (key.length < MIN_SECRET_BYTES) {
            throw new IllegalStateException("JWT_SECRET is too short: it must decode to at least " + MIN_SECRET_BYTES
                    + " bytes (256 bits) for HS256, but decodes to " + key.length + ". " + GENERATE_HINT);
        }
        return new SecretKeySpec(key, "HmacSHA256");
    }

    /** The decoder with TixRush's validation rules; package-visible so tests can use a controlled clock. */
    static JwtDecoder decoder(SecretKey key, Clock clock) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(ALGORITHM).build();
        JwtTimestampValidator timestamps = new JwtTimestampValidator();
        timestamps.setClock(clock);
        timestamps.setAllowEmptyExpiryClaim(false);
        List<OAuth2TokenValidator<Jwt>> validators = List.of(
                timestamps,
                new JwtClaimValidator<Object>(JwtClaimNames.EXP, exp -> exp != null),
                new JwtClaimValidator<String>(JwtClaimNames.SUB, sub -> sub != null && !sub.isBlank()));
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(validators));
        return decoder;
    }
}
