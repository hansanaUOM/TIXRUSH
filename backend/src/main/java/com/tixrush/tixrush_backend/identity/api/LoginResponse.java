package com.tixrush.tixrush_backend.identity.api;

import java.time.Instant;

import com.tixrush.tixrush_backend.identity.application.AccessTokenIssuer.IssuedAccessToken;

/**
 * Successful login (plan T016): {@code {accessToken, tokenType: "Bearer", expiresAt}}. Send the token as
 * {@code Authorization: Bearer <accessToken>}; there is no refresh token (D-06): log in again after {@code expiresAt}.
 *
 * @param accessToken signed JWT
 * @param tokenType   always {@code Bearer}
 * @param expiresAt   expiry (UTC, ISO-8601)
 */
public record LoginResponse(String accessToken, String tokenType, Instant expiresAt) {

    static final String BEARER = "Bearer";

    static LoginResponse from(IssuedAccessToken token) {
        return new LoginResponse(token.value(), BEARER, token.expiresAt());
    }

    @Override
    public String toString() {
        return "LoginResponse[accessToken=<hidden>, tokenType=" + tokenType + ", expiresAt=" + expiresAt + "]";
    }
}
