/**
 * Reservation module: temporary holds and their lifecycle.
 *
 * <p>Belongs here: the {@code reservations} and {@code customer_pool_usage} tables, the reservation state machine,
 * hold creation with per-request and per-customer limits, idempotency keys, customer cancellation and the hold expiry
 * worker. Every state transition is a conditional update. Boundary: reservation changes stock only through the
 * {@code inventory} module's application service, in the same short transaction as the state change; it never calls
 * the payment provider and never creates orders or tickets.
 */
package com.tixrush.tixrush_backend.reservation;
