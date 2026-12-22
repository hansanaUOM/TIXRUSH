package com.tixrush.tixrush_backend.inventory.application;

import java.time.Instant;

import com.tixrush.tixrush_backend.inventory.domain.InventoryPool;
import com.tixrush.tixrush_backend.inventory.domain.InventoryPoolStatus;
import com.tixrush.tixrush_backend.inventory.domain.InventorySourceType;

/**
 * An inventory pool as returned by {@link InventoryService} (T026). The {@link InventoryPool} entity itself never
 * leaves the inventory module (decisions D-03, D-04).
 */
public record InventoryPoolDetails(long id, InventorySourceType sourceType, long sourceId, int totalQuantity,
        int availableQuantity, int heldQuantity, int soldQuantity, InventoryPoolStatus status, Instant createdAt,
        Instant updatedAt) {

    static InventoryPoolDetails from(InventoryPool pool) {
        return new InventoryPoolDetails(pool.getId(), pool.getSourceType(), pool.getSourceId(),
                pool.getTotalQuantity(), pool.getAvailableQuantity(), pool.getHeldQuantity(), pool.getSoldQuantity(),
                pool.getStatus(), pool.getCreatedAt(), pool.getUpdatedAt());
    }
}
