package com.tixrush.tixrush_backend.catalog.domain;

import static com.tixrush.tixrush_backend.catalog.domain.CatalogRules.requireNonNull;
import static com.tixrush.tixrush_backend.catalog.domain.CatalogRules.requirePositive;
import static com.tixrush.tixrush_backend.catalog.domain.CatalogRules.requireText;
import static com.tixrush.tixrush_backend.catalog.domain.CatalogRules.toStoredPrecision;

import java.math.BigDecimal;
import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import com.tixrush.tixrush_backend.shared.error.ConflictException;

/**
 * A ticket category of an {@link Event}, with its own price, sellable quantity and per-customer limit (FR-06/FR-07;
 * table {@code ticket_categories}, Flyway {@code V3__create_events_and_ticket_categories.sql}).
 *
 * <p>Invariants (enforced here and again by the database): the event is set; the name is non-blank, has no
 * leading/trailing whitespace (it is stripped) and fits its column; the price is non-negative with at most two decimal
 * places and fits {@code DECIMAL(12,2)}; sellable quantity and per-user limit are positive; {@code updatedAt} is never
 * before {@code createdAt}. A name is unique within its event, case-insensitively: only the database can guarantee
 * that ({@code uk_ticket_categories_event_name}), also under concurrent inserts.
 *
 * <p>The price is in the single platform currency ({@code tixrush.currency}, decision D-10), which is configuration and
 * therefore not stored per row. It is kept with scale 2, exactly as stored, so {@code 2500} and {@code 2500.00} are
 * the same in memory and in MySQL. A value with more than two decimal places is rejected rather than rounded: rounding
 * money silently is never correct.
 *
 * <p>The sellable quantity is the quantity the organiser configures for a draft. It is not stock: on publish the
 * inventory module creates an inventory pool from it (T026/T027) and from then on owns available/held/sold counts.
 *
 * <p><b>Draft-only (T023):</b> a category can be created ({@link #TicketCategory constructor}) or changed
 * ({@link #update}) only while its event is {@link EventStatus#DRAFT} ({@link Event#requireDraft()}, 409
 * {@code INVALID_STATE_TRANSITION}); removal is guarded the same way by the application service. Callers acting on a
 * persisted event hold the event's row lock for the whole transaction, so the status cannot change before commit.
 */
@Entity
@Table(name = "ticket_categories")
public class TicketCategory {

    /** Column length of {@code ticket_categories.name}. */
    public static final int NAME_MAX_LENGTH = 100;

    /** Decimal places of {@code ticket_categories.price} ({@code DECIMAL(12,2)}). */
    public static final int PRICE_SCALE = 2;

    /** Total digits of {@code ticket_categories.price} ({@code DECIMAL(12,2)}). */
    public static final int PRICE_PRECISION = 12;

    /** Largest storable price, {@code 9999999999.99}. */
    public static final BigDecimal MAX_PRICE = new BigDecimal("9999999999.99");

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "event_id", nullable = false, updatable = false)
    private Event event;

    @Column(name = "name", nullable = false, length = NAME_MAX_LENGTH)
    private String name;

    @Column(name = "price", nullable = false, precision = PRICE_PRECISION, scale = PRICE_SCALE)
    private BigDecimal price;

    @Column(name = "sellable_quantity", nullable = false)
    private int sellableQuantity;

    @Column(name = "per_user_limit", nullable = false)
    private int perUserLimit;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** For JPA only. */
    protected TicketCategory() {
    }

    /**
     * Creates a ticket category for an event.
     *
     * @param event            the event this category belongs to
     * @param name             non-blank; surrounding whitespace is stripped; at most {@value #NAME_MAX_LENGTH}
     *                         characters after stripping
     * @param price            non-negative, at most two decimal places, at most {@code 9999999999.99}
     * @param sellableQuantity positive number of tickets the organiser wants to sell
     * @param perUserLimit     positive maximum quantity one customer may hold or buy in this category
     * @param now              current time from the injected UTC {@code Clock}
     * @throws ConflictException        {@code INVALID_STATE_TRANSITION} if the event is not a draft
     * @throws IllegalArgumentException if any other rule above is violated
     */
    public TicketCategory(Event event, String name, BigDecimal price, int sellableQuantity, int perUserLimit,
            Instant now) {
        requireNonNull(event, "event").requireDraft();
        this.event = event;
        this.name = requireValidName(name);
        this.price = requireValidPrice(price);
        this.sellableQuantity = requirePositive(sellableQuantity, "sellableQuantity");
        this.perUserLimit = requirePositive(perUserLimit, "perUserLimit");
        this.createdAt = toStoredPrecision(requireNonNull(now, "now"));
        this.updatedAt = this.createdAt;
    }

    /**
     * Replaces all editable values (PUT semantics, T023), with the constructor's rules. The event never changes.
     * Everything is validated before any field changes, so a rejected update leaves the category untouched. A new name
     * that another category of the same event already uses is rejected by the database when the change is flushed.
     *
     * @param now current time from the injected UTC {@code Clock}; must not be before {@link #getCreatedAt()}
     * @throws ConflictException        {@code INVALID_STATE_TRANSITION} if the event is not a draft
     * @throws IllegalArgumentException if any other rule is violated
     */
    public void update(String name, BigDecimal price, int sellableQuantity, int perUserLimit, Instant now) {
        event.requireDraft();
        String newName = requireValidName(name);
        BigDecimal newPrice = requireValidPrice(price);
        requirePositive(sellableQuantity, "sellableQuantity");
        requirePositive(perUserLimit, "perUserLimit");
        Instant updated = toStoredPrecision(requireNonNull(now, "now"));
        if (updated.isBefore(createdAt)) {
            throw new IllegalArgumentException("now must not be before createdAt");
        }
        this.name = newName;
        this.price = newPrice;
        this.sellableQuantity = sellableQuantity;
        this.perUserLimit = perUserLimit;
        this.updatedAt = updated;
    }

    private static String requireValidName(String name) {
        return requireText(name == null ? null : name.strip(), "name", NAME_MAX_LENGTH);
    }

    private static BigDecimal requireValidPrice(BigDecimal price) {
        requireNonNull(price, "price");
        if (price.signum() < 0) {
            throw new IllegalArgumentException("price must not be negative");
        }
        if (price.stripTrailingZeros().scale() > PRICE_SCALE) {
            throw new IllegalArgumentException("price must not have more than " + PRICE_SCALE + " decimal places");
        }
        if (price.compareTo(MAX_PRICE) > 0) {
            throw new IllegalArgumentException("price must not be greater than " + MAX_PRICE.toPlainString());
        }
        return price.setScale(PRICE_SCALE);
    }

    public Long getId() {
        return id;
    }

    /** The owning event; a lazy proxy when loaded from the database (its {@code getId()} needs no query). */
    public Event getEvent() {
        return event;
    }

    public String getName() {
        return name;
    }

    /** Always scale 2. */
    public BigDecimal getPrice() {
        return price;
    }

    public int getSellableQuantity() {
        return sellableQuantity;
    }

    public int getPerUserLimit() {
        return perUserLimit;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    @Override
    public String toString() {
        return "TicketCategory[id=" + id + ", name=" + name + "]";
    }
}
