package com.tixrush.tixrush_backend.identity.domain;

/**
 * Account status. Stored by constant name in {@code users.status}; the database CHECK constraint lists the same names,
 * so renaming or adding a constant needs a new Flyway migration. Suspended users cannot log in (T016, T019).
 */
public enum UserStatus {
    ACTIVE,
    SUSPENDED
}
