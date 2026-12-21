package com.tixrush.tixrush_backend.identity.api;

import java.time.Instant;

import com.tixrush.tixrush_backend.identity.application.RegisteredUser;

/**
 * Public representation of a user account. Deliberately has no password or hash field.
 *
 * @param id          user id
 * @param email       normalised (lower-case) email address
 * @param displayName display name
 * @param role        {@code CUSTOMER}, {@code ORGANISER} or {@code ADMIN}
 * @param status      {@code ACTIVE} or {@code SUSPENDED}
 * @param createdAt   creation time (UTC, ISO-8601)
 */
public record UserResponse(long id, String email, String displayName, String role, String status,
        Instant createdAt) {

    static UserResponse from(RegisteredUser user) {
        return new UserResponse(user.id(), user.email(), user.displayName(), user.role().name(),
                user.status().name(), user.createdAt());
    }
}
