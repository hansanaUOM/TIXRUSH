package com.tixrush.tixrush_backend.shared.security;

import java.util.Collection;
import java.util.List;
import java.util.Set;

import org.springframework.core.convert.converter.Converter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Turns the {@code role} claim of an already verified access token into exactly one Spring Security role authority
 * (T017): {@code CUSTOMER} → {@code ROLE_CUSTOMER}, {@code ORGANISER} → {@code ROLE_ORGANISER}, {@code ADMIN} →
 * {@code ROLE_ADMIN}.
 *
 * <ul>
 *   <li>The claim is trusted only because the token's HS256 signature was verified: it was written by
 *       {@code identity.application.AccessTokenIssuer} from the role stored in the database. No request parameter,
 *       body or header is ever consulted.</li>
 *   <li><b>Allow-list, not prefixing:</b> only the three exact names above are mapped. A missing, blank, non-string,
 *       lower-case, already prefixed ({@code ROLE_ADMIN}) or unknown value grants <em>no</em> role authority, so such a
 *       token can reach only endpoints that merely require authentication. It can never invent an authority.</li>
 *   <li>The names mirror {@code identity.domain.Role}; {@code shared} must not depend on a business module (D-03), so
 *       the list is repeated here and a unit test fails if the two drift apart.</li>
 * </ul>
 *
 * Used inside Spring's {@code JwtAuthenticationConverter}, which also adds Spring Security 7's {@code FACTOR_BEARER}
 * authority and makes the {@code sub} claim the principal name.
 */
public final class JwtRoleAuthoritiesConverter implements Converter<Jwt, Collection<GrantedAuthority>> {

    /** Claim written by {@code AccessTokenIssuer.ROLE_CLAIM}. */
    public static final String ROLE_CLAIM = "role";

    /** Spring Security's prefix for role authorities, as checked by {@code hasRole(...)}. */
    public static final String ROLE_PREFIX = "ROLE_";

    /** The role names the backend issues (= {@code identity.domain.Role} constants). */
    static final Set<String> KNOWN_ROLES = Set.of("CUSTOMER", "ORGANISER", "ADMIN");

    @Override
    public Collection<GrantedAuthority> convert(Jwt jwt) {
        if (jwt.getClaims().get(ROLE_CLAIM) instanceof String role && KNOWN_ROLES.contains(role)) {
            return List.of(new SimpleGrantedAuthority(ROLE_PREFIX + role));
        }
        return List.of();
    }
}
