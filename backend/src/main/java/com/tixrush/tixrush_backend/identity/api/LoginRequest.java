package com.tixrush.tixrush_backend.identity.api;

import jakarta.validation.constraints.NotBlank;

/**
 * Body of {@code POST /api/v1/auth/login}. Only presence is validated here: format and length rules are not applied,
 * because a malformed or over-long value simply cannot match an account and must produce the same
 * {@code 401 INVALID_CREDENTIALS} as any other wrong credentials. Any other JSON property (e.g. {@code role}) is not
 * bound. The password is used exactly as sent.
 *
 * @param email    as entered; normalised by the service
 * @param password as entered
 */
public record LoginRequest(@NotBlank String email, @NotBlank String password) {

    /** Never include the password or email, even in debug output. */
    @Override
    public String toString() {
        return "LoginRequest[]";
    }
}
