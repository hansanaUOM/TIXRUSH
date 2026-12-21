package com.tixrush.tixrush_backend.inventory.application;

import com.tixrush.tixrush_backend.shared.error.ConflictException;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;

/**
 * A pool for this catalogue item already exists (T026): {@link InventoryService#createPool} lost against the unique key
 * {@code uk_inventory_pools_source}. A {@link ConflictException} with the existing code
 * {@link ErrorCode#INVALID_STATE_TRANSITION} (409, no new error code): a pool exists only once its item has been
 * published, so asking for a second one means the item was already published. T027/T028 change the sale's status with a
 * conditional update before creating pools, so in a correct publish this is a backstop, not an expected path; being a
 * runtime exception, it rolls the caller's whole transaction back. A dedicated type so callers and tests can tell it
 * apart from other conflicts.
 */
public class InventoryPoolAlreadyExistsException extends ConflictException {

    static final String DETAIL = "Inventory has already been provisioned for this item.";

    public InventoryPoolAlreadyExistsException() {
        super(ErrorCode.INVALID_STATE_TRANSITION, DETAIL);
    }
}
