package com.tixrush.tixrush_backend.shared.security;

import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/**
 * The single place that reads "who is calling" from Spring Security (T017): the user id is the verified access token's
 * {@code sub} claim. Controllers call {@link #id()} instead of touching {@link SecurityContextHolder} or JWT claims
 * themselves, and never take a user id from the request for "my ..." operations.
 *
 * <p>Safe by default: if the request is not authenticated with a bearer token (no authentication, anonymous, another
 * authentication type, or a {@code sub} that is not a positive number) it throws
 * {@link AuthenticationCredentialsNotFoundException}. Thrown during MVC handling, that exception is passed to Spring
 * Security's exception handling and answered with the usual 401 ProblemDetail; its message never reaches the client.
 */
public final class CurrentUser {

    private CurrentUser() {
    }

    /**
     * The authenticated user's id.
     *
     * @throws AuthenticationCredentialsNotFoundException if there is no authenticated bearer-token user
     */
    public static long id() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken jwtAuthentication && jwtAuthentication.isAuthenticated()) {
            Long id = parseId(jwtAuthentication.getToken().getSubject());
            if (id != null) {
                return id;
            }
        }
        throw new AuthenticationCredentialsNotFoundException("No authenticated bearer-token user");
    }

    private static Long parseId(String subject) {
        if (subject == null) {
            return null;
        }
        try {
            long id = Long.parseLong(subject);
            return id > 0 ? id : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
