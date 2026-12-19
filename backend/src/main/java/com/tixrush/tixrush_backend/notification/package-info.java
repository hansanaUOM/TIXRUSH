/**
 * Notification module: telling customers what happened.
 *
 * <p>Belongs here: the {@code notifications} table and idempotent handlers that turn published outbox events (for
 * example hold expired or payment confirmed) into in-app notifications, plus the API to list and mark them read.
 * Boundary: notification reacts to events after the fact; it never changes reservation, payment, order or inventory
 * state, and a failed notification never rolls back a business transaction.
 */
package com.tixrush.tixrush_backend.notification;
