package com.tixrush.tixrush_backend.inventory.domain;

/**
 * Status of an {@link InventoryPool} (plan §4.4). Stored by constant name in {@code inventory_pools.status}; the
 * database accepts exactly these names ({@code ck_inventory_pools_status}), so renaming a constant needs a migration.
 *
 * <p>T026 only creates {@link #ACTIVE} pools. Closing a pool when its sale is cancelled belongs to T027/T028.
 */
public enum InventoryPoolStatus {

    /** The sale is published: new holds may be taken from the pool (T031). */
    ACTIVE,

    /** The sale was cancelled: no new holds; existing holds may still be released or confirmed. */
    CLOSED
}
