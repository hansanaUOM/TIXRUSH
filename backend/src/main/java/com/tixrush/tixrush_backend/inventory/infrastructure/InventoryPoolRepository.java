package com.tixrush.tixrush_backend.inventory.infrastructure;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.tixrush.tixrush_backend.inventory.domain.InventoryPool;
import com.tixrush.tixrush_backend.inventory.domain.InventorySourceType;

/**
 * Persistence for {@link InventoryPool} (T026). Internal to the inventory module: other modules use
 * {@code InventoryService}, never this repository (decision D-03). Counter changes (T031) will be single conditional
 * {@code UPDATE}s added here with their task, not entity modifications.
 */
public interface InventoryPoolRepository extends JpaRepository<InventoryPool, Long> {

    /** Name of the unique key on {@code (source_type, source_id)}: at most one pool per catalogue item. */
    String SOURCE_UNIQUE_CONSTRAINT = "uk_inventory_pools_source";

    /** The pool of one catalogue item, if provisioned; served by {@value #SOURCE_UNIQUE_CONSTRAINT}. */
    Optional<InventoryPool> findBySourceTypeAndSourceId(InventorySourceType sourceType, long sourceId);
}
