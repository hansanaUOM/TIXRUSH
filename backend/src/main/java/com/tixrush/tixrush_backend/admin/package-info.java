/**
 * Admin module: platform-wide summaries for administrators.
 *
 * <p>Belongs here: administrator-only read APIs such as sales, reservation and payment summaries, composed from
 * other modules' application services. Boundary: admin owns no tables and no business rules; it never reads or writes
 * other modules' tables directly. User management lives in {@code identity}, and the audit log in {@code audit}.
 */
package com.tixrush.tixrush_backend.admin;
