/**
 * Inventory module: the authoritative stock counters.
 *
 * <p>Belongs here: the {@code inventory_pools} table and the atomic hold, release and confirm operations, each a
 * single conditional {@code UPDATE} with an affected-row check, backed by database CHECK constraints that keep
 * {@code available + held + sold = total}. Boundary: inventory knows nothing about customers, reservations, payments
 * or sale windows; it only moves quantities between counters when asked. No other module updates pool quantities
 * directly. This module depends only on the shared kernel.
 */
package com.tixrush.tixrush_backend.inventory;
