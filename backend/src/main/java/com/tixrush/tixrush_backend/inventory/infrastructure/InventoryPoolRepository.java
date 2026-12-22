package com.tixrush.tixrush_backend.inventory.infrastructure;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.tixrush.tixrush_backend.inventory.domain.InventoryPool;
import com.tixrush.tixrush_backend.inventory.domain.InventoryPoolStatus;
import com.tixrush.tixrush_backend.inventory.domain.InventorySourceType;

/**
 * Persistence for {@link InventoryPool} (T026). Internal to the inventory module: other modules use
 * {@code InventoryService}, never this repository (decision D-03). Status and counter changes are single conditional
 * {@code UPDATE}s (closing T027; hold/release/confirm T031), not entity modifications.
 */
public interface InventoryPoolRepository extends JpaRepository<InventoryPool, Long> {

    /** Name of the unique key on {@code (source_type, source_id)}: at most one pool per catalogue item. */
    String SOURCE_UNIQUE_CONSTRAINT = "uk_inventory_pools_source";

    /** The pool of one catalogue item, if provisioned; served by {@value #SOURCE_UNIQUE_CONSTRAINT}. */
    Optional<InventoryPool> findBySourceTypeAndSourceId(InventorySourceType sourceType, long sourceId);

    /**
     * The pools of several items of one source type in a single query (T029: availability of a page of categories),
     * served by {@value #SOURCE_UNIQUE_CONSTRAINT}. Items without a pool are simply absent.
     */
    List<InventoryPool> findBySourceTypeAndSourceIdIn(InventorySourceType sourceType, Collection<Long> sourceIds);

    /**
     * ACTIVE → CLOSED for the pools of the given items of <b>one</b> source type (T027), as a single conditional
     * {@code UPDATE ... WHERE source_type = ? AND source_id IN (...) AND status = 'ACTIVE'} (decision D-13 style):
     * pools of the other source type can never match, already-closed pools are not touched, and the quantity counters
     * are not part of the statement. Returns the number of rows changed. Served by {@value #SOURCE_UNIQUE_CONSTRAINT}.
     * Pending changes are flushed first; the persistence context is <b>not</b> cleared, so the caller's managed
     * entities (e.g. the event being cancelled) keep their changes.
     */
    @Modifying(flushAutomatically = true)
    @Query("""
            UPDATE InventoryPool p SET p.status = :closed, p.updatedAt = :now
            WHERE p.sourceType = :sourceType AND p.sourceId IN :sourceIds AND p.status = :active""")
    int closeActivePools(@Param("sourceType") InventorySourceType sourceType,
            @Param("sourceIds") Collection<Long> sourceIds, @Param("now") Instant now,
            @Param("active") InventoryPoolStatus active, @Param("closed") InventoryPoolStatus closed);
}
