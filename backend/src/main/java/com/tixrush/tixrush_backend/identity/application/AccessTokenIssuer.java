package com.tixrush.tixrush_backend.identity.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import com.tixrush.tixrush_backend.identity.domain.User;
import com.tixrush.tixrush_backend.shared.security.JwtProperties;
import com.tixrush.tixrush_backend.shared.security.JwtRoleAuthoritiesConverter;

import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Component;

/**
 * Issues signed access tokens (decision D-06, T016): HS256 JWTs with exactly the claims of the plan.
 *
 * <ul>
 *   <li>{@code sub}: the user's database id (string), the identity later requests are authenticated as;</li>
 *   <li>{@code role}: the user's role <em>as stored in the database</em> ({@code CUSTOMER}, {@code ORGANISER},
 *       {@code ADMIN}); turned into a {@code ROLE_*} authority by {@code JwtRoleAuthoritiesConverter} (T017);</li>
 *   <li>{@code iat}, {@code exp}: issue time from the injected UTC {@link Clock} and issue time + TTL
 *       ({@code tixrush.jwt.access-token-ttl}, default 60 minutes), in whole seconds as JWT requires.</li>
 * </ul>
 * No email, name, status or password data is put in the token: it is only base64-encoded, not encrypted.
 */
@Component
public class AccessTokenIssuer {

    /** Claim carrying the database role. */
    public static final String ROLE_CLAIM = JwtRoleAuthoritiesConverter.ROLE_CLAIM;

    private final JwtEncoder jwtEncoder;
    private final Clock clock;
    private final Duration ttl;

    public AccessTokenIssuer(JwtEncoder jwtEncoder, Clock clock, JwtProperties jwtProperties) {
        this.jwtEncoder = jwtEncoder;
        this.clock = clock;
        this.ttl = jwtProperties.accessTokenTtl();
    }

    /** Issues a token for a persisted user; the caller has already checked credentials and status. */
    public IssuedAccessToken issueFor(User user) {
        if (user.getId() == null) {
            throw new IllegalArgumentException("Tokens are issued only for persisted users");
        }
        Instant issuedAt = Instant.now(clock).truncatedTo(ChronoUnit.SECONDS);
        Instant expiresAt = issuedAt.plus(ttl);
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .subject(user.getId().toString())
                .claim(ROLE_CLAIM, user.getRole().name())
                .issuedAt(issuedAt)
                .expiresAt(expiresAt)
                .build();
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        String token = jwtEncoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
        return new IssuedAccessToken(token, expiresAt);
    }

    /**
     * A signed access token and its expiry. {@link #toString()} hides the token value, so it cannot end up in logs by
     * accident.
     */
    public record IssuedAccessToken(String value, Instant expiresAt) {

        @Override
        public String toString() {
            return "IssuedAccessToken[value=<hidden>, expiresAt=" + expiresAt + "]";
        }
    }
}
