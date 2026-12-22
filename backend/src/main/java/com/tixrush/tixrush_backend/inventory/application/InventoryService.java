package com.tixrush.tixrush_backend.inventory.application;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tixrush.tixrush_backend.inventory.domain.InventoryPool;
import com.tixrush.tixrush_backend.inventory.domain.InventoryPoolStatus;
import com.tixrush.tixrush_backend.inventory.domain.InventorySourceType;
import com.tixrush.tixrush_backend.inventory.infrastructure.InventoryPoolRepository;
import com.tixrush.tixrush_backend.shared.persistence.UniqueConstraintViolations;

/**
 * The inventory module's public application contract (decision D-03): other modules provision and (from T031) move
 * stock only through this service, never through {@link InventoryPoolRepository}. T026 provides pool creation, T027
 * pool closing ({@link #closePools}); the hold, release and confirm operations (single conditional {@code UPDATE}s, decision D-13) are added by T031.
 */
@Service
public class InventoryService {

    private static final Logger log = LoggerFactory.getLogger(InventoryService.class);

    private final InventoryPoolRepository poolRepository;
    private final Clock clock;

    public InventoryService(InventoryPoolRepository poolRepository, Clock clock) {
        this.poolRepository = poolRepository;
        this.clock = clock;
    }

    /**
     * Provisions the {@code ACTIVE} pool of one catalogue item: total = available = sellable quantity, nothing held or
     * sold. Called by the catalog module when the item's event or flash sale is published (T027/T028).
     *
     * <p>Transactional: joins the caller's transaction (T027/T028 create all pools of a sale in the publish's own
     * transaction, so a failure leaves no partial pools), or runs in its own when there is none. The row is inserted
     * and flushed inside this method, so a duplicate is detected here.
     *
     * <p>Duplicates: the unique key {@value InventoryPoolRepository#SOURCE_UNIQUE_CONSTRAINT} is the authority, also
     * when two transactions race (the second insert waits for the first and fails once it commits). There is no
     * read-before-insert check: it could not prevent that race. Only a violation of exactly that key becomes an
     * {@link InventoryPoolAlreadyExistsException}; any other integrity failure is rethrown unchanged. Either way the
     * exception marks the surrounding transaction for rollback.
     *
     * @throws InventoryPoolAlreadyExistsException {@code 409 INVALID_STATE_TRANSITION} if the item already has a pool
     * @throws IllegalArgumentException            if the command or source type is missing, or the id or quantity is
     *                                             not positive
     */
    @Transactional
    public InventoryPoolDetails createPool(NewInventoryPool command) {
        if (command == null) {
            throw new IllegalArgumentException("command must not be null");
        }
        InventoryPool pool = new InventoryPool(command.sourceType(), command.sourceId(), command.sellableQuantity(),
                Instant.now(clock));
        try {
            poolRepository.saveAndFlush(pool);
        } catch (DataIntegrityViolationException ex) {
            if (UniqueConstraintViolations.isViolationOf(ex, InventoryPoolRepository.SOURCE_UNIQUE_CONSTRAINT)) {
                throw new InventoryPoolAlreadyExistsException();
            }
            throw ex;
        }
        log.info("Inventory pool id={} created for {} id={} with total quantity {}", pool.getId(),
                pool.getSourceType(), pool.getSourceId(), pool.getTotalQuantity());
        return InventoryPoolDetails.from(pool);
    }

    /**
     * Read-only: the pools of the given items of one source type, by source id, in one query (T029 public catalogue
     * availability; T030 will use it with {@code SALE_PRODUCT}). Restricted to {@code sourceType}, so a pool of the
     * other source type with the same numeric id is never returned. Items without a pool are absent from the map; the
     * caller decides how to treat that (it is an inconsistency for a published item). Joins the caller's transaction.
     *
     * @param sourceType the kind of the items; not {@code null}
     * @param sourceIds  the items' ids; empty → empty map without a query
     */
    @Transactional(readOnly = true)
    public Map<Long, InventoryPoolDetails> findPools(InventorySourceType sourceType, Collection<Long> sourceIds) {
        if (sourceType == null || sourceIds == null) {
            throw new IllegalArgumentException("sourceType and sourceIds must not be null");
        }
        if (sourceIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, InventoryPoolDetails> pools = new HashMap<>();
        for (InventoryPool pool : poolRepository.findBySourceTypeAndSourceIdIn(sourceType, Set.copyOf(sourceIds))) {
            pools.put(pool.getSourceId(), InventoryPoolDetails.from(pool));
        }
        return Map.copyOf(pools);
    }

    /**
     * Closes the ACTIVE pools of the given catalogue items of one source type: status ACTIVE → CLOSED, so no new holds
     * can be taken (T031 holds require {@code status = 'ACTIVE'}). The counters, existing holds and sales are not
     * changed and nothing is deleted. Called by the catalog module when a published event (T027) or flash sale (T028)
     * is cancelled.
     *
     * <p>One conditional {@code UPDATE} restricted to {@code sourceType}, so pools of the other source type that share a
     * numeric id are never touched. Transactional: joins the caller's cancellation transaction ({@code REQUIRED}).
     *
     * <p>Every listed item must have exactly one ACTIVE pool: a published item always has one, so a missing or
     * already-closed pool means the data is inconsistent. That is not concealed: an {@link IllegalStateException}
     * (a server error, {@code 500 INTERNAL_ERROR} to clients) is thrown after the statement ran, which rolls back the
     * whole caller transaction, including the pools this statement already closed and the status change.
     *
     * @param sourceType the kind of the items; not {@code null}
     * @param sourceIds  the items' ids (positive; duplicates are ignored); empty → nothing to do
     * @return the number of pools closed (the number of distinct ids)
     * @throws IllegalArgumentException for a missing source type or ids, or a non-positive id
     * @throws IllegalStateException    if any listed item has no ACTIVE pool
     */
    @Transactional
    public int closePools(InventorySourceType sourceType, Collection<Long> sourceIds) {
        if (sourceType == null) {
            throw new IllegalArgumentException("sourceType must not be null");
        }
        if (sourceIds == null) {
            throw new IllegalArgumentException("sourceIds must not be null");
        }
        Set<Long> ids = new LinkedHashSet<>();
        for (Long id : sourceIds) {
            if (id == null || id <= 0) {
                throw new IllegalArgumentException("sourceIds must be positive");
            }
            ids.add(id);
        }
        if (ids.isEmpty()) {
            return 0;
        }
        int closed = poolRepository.closeActivePools(sourceType, ids,
                Instant.now(clock).truncatedTo(ChronoUnit.MICROS), InventoryPoolStatus.ACTIVE,
                InventoryPoolStatus.CLOSED);
        if (closed != ids.size()) {
            throw new IllegalStateException("Expected " + ids.size() + " ACTIVE inventory pools of " + sourceType
                    + " but closed " + closed + "; a pool is missing or already closed");
        }
        log.info("Closed {} inventory pools of {} ids={}", closed, sourceType, ids);
        return closed;
    }
}
