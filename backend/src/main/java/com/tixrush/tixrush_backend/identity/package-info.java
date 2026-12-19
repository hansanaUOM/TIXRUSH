/**
 * Identity module: user accounts and who the caller is.
 *
 * <p>Belongs here: the {@code users} table, customer registration, password hashing, login and JWT issuance, roles
 * ({@code CUSTOMER}, {@code ORGANISER}, {@code ADMIN}), account status, administrator bootstrap and user management.
 * Boundary: identity authenticates users and knows their role, but it does not decide whether a user may act on
 * another module's objects; ownership checks (for example "this reservation belongs to the caller") are enforced by
 * the module that owns the object.
 */
package com.tixrush.tixrush_backend.identity;
