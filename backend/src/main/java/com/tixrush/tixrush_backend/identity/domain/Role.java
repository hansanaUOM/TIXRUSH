package com.tixrush.tixrush_backend.identity.domain;

/**
 * A user's single role (decision D-06). Stored by constant name in {@code users.role}; the database CHECK constraint
 * lists the same names, so renaming or adding a constant needs a new Flyway migration.
 */
public enum Role {
    CUSTOMER,
    ORGANISER,
    ADMIN
}
