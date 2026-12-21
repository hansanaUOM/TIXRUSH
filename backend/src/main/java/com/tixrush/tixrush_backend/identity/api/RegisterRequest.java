package com.tixrush.tixrush_backend.identity.api;

import com.tixrush.tixrush_backend.identity.domain.User;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Body of {@code POST /api/v1/auth/register}.
 *
 * <p>Only these three properties exist. Anything else in the JSON, such as {@code "role": "ADMIN"}, is not bound to
 * any field and has no effect: the account is always a customer ({@code UserRegistrationService}).
 *
 * <p>Surrounding whitespace is removed from {@code email} and {@code displayName} before validation (the email is
 * lower-cased later by {@code EmailAddress}). The password is used exactly as sent: never trimmed or truncated.
 *
 * @param email       required, valid format, at most 254 characters once normalised
 * @param password    required, at least 8 characters and at most 72 UTF-8 bytes ({@link PasswordLength})
 * @param displayName required, not blank, at most 100 characters
 */
public record RegisterRequest(
        @NotBlank @Email @StorableEmailAddress String email,
        @NotBlank @PasswordLength String password,
        @NotBlank @Size(max = User.DISPLAY_NAME_MAX_LENGTH) String displayName) {

    public RegisterRequest {
        email = email == null ? null : email.strip();
        displayName = displayName == null ? null : displayName.strip();
    }

    /** Never include the password, even in debug output. */
    @Override
    public String toString() {
        return "RegisterRequest[displayName=" + displayName + "]";
    }
}
