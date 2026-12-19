/**
 * Payment module: simulated checkout and payment outcomes.
 *
 * <p>Belongs here: the {@code payments} and {@code payment_callbacks} tables, the simulated payment provider, the
 * checkout flow, signed callback ingestion, payment timeouts and the failed-payment policy. Boundary: the provider is
 * never called inside a database transaction; payment drives reservation transitions and order creation only through
 * the {@code reservation} and {@code order} application services, and it never stores real card data.
 */
package com.tixrush.tixrush_backend.payment;
