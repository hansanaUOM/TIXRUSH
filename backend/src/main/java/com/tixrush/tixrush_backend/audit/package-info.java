/**
 * Audit module: an append-only record of sensitive actions.
 *
 * <p>Belongs here: the {@code audit_logs} table, an application service other modules call to record actions such
 * as publishing or cancelling a sale and changing a user's role or status, and the administrator read API for the
 * log. Boundary: audit records decisions made elsewhere; it never decides, blocks or alters a business action, and
 * entries are never updated or deleted through the application.
 */
package com.tixrush.tixrush_backend.audit;
