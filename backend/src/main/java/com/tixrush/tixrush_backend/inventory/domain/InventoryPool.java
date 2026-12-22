package com.tixrush.tixrush_backend.inventory.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * The authoritative stock counters of one sellable catalogue item (decision D-12; table {@code inventory_pools}, Flyway
 * {@code V5__create_inventory_pools.sql}).
 *
 * <p><b>Source.</b> {@code (sourceType, sourceId)} identifies the item: a ticket category or a sale product, referenced
 * by id only (decision D-03). There is no foreign key behind it (one foreign key cannot reference two tables); the
 * catalog module creates the pool for an item it has just locked, when its event or flash sale is published
 * (T027/T028). At most one pool exists per source ({@code uk_inventory_pools_source}).
 *
 * <p><b>Invariant</b> (SRS §4.1): every counter is non-negative and {@code available + held + sold = total}. A new pool
 * starts {@link InventoryPoolStatus#ACTIVE} with everything available. The invariant is enforced by MySQL CHECK
 * constraints, which are the authority: the counters are changed later only by single conditional {@code UPDATE}s
 * (holds, releases, confirmations; T031, decision D-13), never through this entity, which therefore has no mutators and
 * maps the counters as not updatable. Timestamps are UTC instants truncated to microseconds (decision D-11); "now"
 * comes from the injected {@code Clock}.
 *
 * <p>Invalid arguments are programming errors (the catalogue item they come from was already validated), reported as
 * {@link IllegalArgumentException}. Never exposed outside the inventory module (decision D-04).
 */
@Entity
@Table(name = "inventory_pools")
public class InventoryPool {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(name = "source_type", nullable = false, updatable = false, length = 20)
    private InventorySourceType sourceType;

    @Column(name = "source_id", nullable = false, updatable = false)
    private long sourceId;

    @Column(name = "total_quantity", nullable = false, updatable = false)
    private int totalQuantity;

    @Column(name = "available_quantity", nullable = false, updatable = false)
    private int availableQuantity;

    @Column(name = "held_quantity", nullable = false, updatable = false)
    private int heldQuantity;

    @Column(name = "sold_quantity", nullable = false, updatable = false)
    private int soldQuantity;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private InventoryPoolStatus status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** For JPA only. */
    protected InventoryPool() {
    }

    /**
     * Provisions a new {@link InventoryPoolStatus#ACTIVE ACTIVE} pool for a catalogue item: total and available
     * quantity are the item's sellable quantity, nothing is held or sold.
     *
     * @param sourceType       the kind of item; not {@code null}
     * @param sourceId         the item's id (positive)
     * @param sellableQuantity the item's sellable quantity (positive)
     * @param now              current time from the injected UTC {@code Clock}
     * @throws IllegalArgumentException if any rule above is violated
     */
    public InventoryPool(InventorySourceType sourceType, long sourceId, int sellableQuantity, Instant now) {
        if (sourceType == null) {
            throw new IllegalArgumentException("sourceType must not be null");
        }
        if (sourceId <= 0) {
            throw new IllegalArgumentException("sourceId must be positive");
        }
        if (sellableQuantity <= 0) {
            throw new IllegalArgumentException("sellableQuantity must be positive");
        }
        if (now == null) {
            throw new IllegalArgumentException("now must not be null");
        }
        this.sourceType = sourceType;
        this.sourceId = sourceId;
        this.totalQuantity = sellableQuantity;
        this.availableQuantity = sellableQuantity;
        this.heldQuantity = 0;
        this.soldQuantity = 0;
        this.status = InventoryPoolStatus.ACTIVE;
        this.createdAt = now.truncatedTo(ChronoUnit.MICROS);
        this.updatedAt = this.createdAt;
    }

    public Long getId() {
        return id;
    }

    public InventorySourceType getSourceType() {
        return sourceType;
    }

    public long getSourceId() {
        return sourceId;
    }

    public int getTotalQuantity() {
        return totalQuantity;
    }

    public int getAvailableQuantity() {
        return availableQuantity;
    }

    public int getHeldQuantity() {
        return heldQuantity;
    }

    public int getSoldQuantity() {
        return soldQuantity;
    }

    public InventoryPoolStatus getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    @Override
    public String toString() {
        return "InventoryPool[id=" + id + ", source=" + sourceType + ":" + sourceId + ", status=" + status + "]";
    }
}
