/**
 * Order module: purchases that completed.
 *
 * <p>Belongs here: the {@code orders} and {@code tickets} tables, creating exactly one order (and its unique,
 * unguessable ticket references) for a confirmed reservation, and the customer's order and ticket read API.
 * Boundary: order does not decide whether a payment succeeded or whether stock is available; it records the result
 * after the {@code payment} and {@code reservation} modules have committed to it.
 */
package com.tixrush.tixrush_backend.order;
