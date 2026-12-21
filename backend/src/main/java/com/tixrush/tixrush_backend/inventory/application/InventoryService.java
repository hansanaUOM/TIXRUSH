package com.tixrush.tixrush_backend.inventory.application;

import java.time.Clock;
import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tixrush.tixrush_backend.inventory.domain.InventoryPool;
import com.tixrush.tixrush_backend.inventory.infrastructure.InventoryPoolRepository;
import com.tixrush.tixrush_backend.shared.persistence.UniqueConstraintViolations;

/**
 * The inventory module's public application contract (decision D-03): other modules provision and (from T031) move
 * stock only through this service, never through {@link InventoryPoolRepository}. T026 provides pool creation; the
 * hold, release and confirm operations (single conditional {@code UPDATE}s, decision D-13) are added by T031.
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
}
