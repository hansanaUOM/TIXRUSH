package com.tixrush.tixrush_backend.shared.security;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * JWT settings (decision D-06), bound from {@code tixrush.jwt.*}.
 *
 * <p>{@code secret} comes from the {@code JWT_SECRET} environment variable (via {@code application.properties}); it
 * is validated when the signing key is created ({@link JwtConfiguration}), not here, so that a malformed value is never
 * echoed in a property-binding failure report. {@link #toString()} never shows it.
 *
 * @param secret         base64-encoded HS256 key, at least 32 random bytes; required
 * @param accessTokenTtl lifetime of issued access tokens; default 60 minutes; must be positive and at most 24 hours
 */
@ConfigurationProperties(prefix = "tixrush.jwt")
public record JwtProperties(String secret, @DefaultValue("PT60M") Duration accessTokenTtl) {

    static final Duration MAX_ACCESS_TOKEN_TTL = Duration.ofHours(24);

    public JwtProperties {
        if (accessTokenTtl == null || accessTokenTtl.isNegative() || accessTokenTtl.isZero()
                || accessTokenTtl.compareTo(MAX_ACCESS_TOKEN_TTL) > 0) {
            throw new IllegalArgumentException("tixrush.jwt.access-token-ttl must be positive and at most 24 hours");
        }
    }

    @Override
    public String toString() {
        return "JwtProperties[secret=" + (secret == null || secret.isBlank() ? "<not set>" : "<hidden>")
                + ", accessTokenTtl=" + accessTokenTtl + "]";
    }
}
