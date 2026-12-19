package com.tixrush.tixrush_backend.identity.application;

import java.time.Instant;

import com.tixrush.tixrush_backend.identity.domain.Role;
import com.tixrush.tixrush_backend.identity.domain.User;
import com.tixrush.tixrush_backend.identity.domain.UserStatus;

/**
 * Result of a registration: the safe, public facts about the new account. Never contains the password hash; the
 * {@link User} entity itself does not leave the application layer (decision D-04).
 */
public record RegisteredUser(long id, String email, String displayName, Role role, UserStatus status,
        Instant createdAt) {

    static RegisteredUser from(User user) {
        return new RegisteredUser(user.getId(), user.getEmail().value(), user.getDisplayName(), user.getRole(),
                user.getStatus(), user.getCreatedAt());
    }
}
