package com.tixrush.tixrush_backend.catalog.domain;

import static com.tixrush.tixrush_backend.catalog.domain.CatalogRules.requireNonNull;
import static com.tixrush.tixrush_backend.catalog.domain.CatalogRules.requirePositive;
import static com.tixrush.tixrush_backend.catalog.domain.CatalogRules.requirePrice;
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
 * A product of a {@link FlashSale}, with its own price, sellable quantity and per-customer limit (FR-05/FR-06; table
 * {@code sale_products}, Flyway {@code V4__create_flash_sales_and_sale_products.sql}). The flash-sale counterpart of
 * {@link TicketCategory}, with the same money and quantity rules.
 *
 * <p>Invariants (enforced here and again by the database): the flash sale is set; the name is non-blank, has no
 * leading/trailing whitespace (it is stripped) and fits its column; the description is absent or non-blank and at most
 * {@value #DESCRIPTION_MAX_LENGTH} characters; the price is non-negative with at most two meaningful decimal places and
 * fits {@code DECIMAL(12,2)} (rejected, never rounded; kept with scale 2); sellable quantity and per-user limit are
 * positive; {@code updatedAt} is never before {@code createdAt}.
 *
 * <p>Names are <b>not</b> unique within a flash sale (T024 decision, see the V4 migration): products are identified by
 * id and may share a name with a different description.
 *
 * <p>The sellable quantity is configuration of a draft, not stock: on publish (T028) the inventory module creates an
 * inventory pool from it (T026). A product can only be created while its flash sale is a
 * {@link FlashSaleStatus#DRAFT DRAFT} ({@link FlashSale#requireDraft()}, 409 {@code INVALID_STATE_TRANSITION}). Editing
 * and removal are added by T025.
 */
@Entity
@Table(name = "sale_products")
public class SaleProduct {

    /** Column length of {@code sale_products.name}. */
    public static final int NAME_MAX_LENGTH = 100;

    /** Maximum length of {@code sale_products.description} ({@code ck_sale_products_description_valid}). */
    public static final int DESCRIPTION_MAX_LENGTH = 5000;

    /** Decimal places of {@code sale_products.price} ({@code DECIMAL(12,2)}). */
    public static final int PRICE_SCALE = CatalogRules.PRICE_SCALE;

    /** Total digits of {@code sale_products.price} ({@code DECIMAL(12,2)}). */
    public static final int PRICE_PRECISION = CatalogRules.PRICE_PRECISION;

    /** Largest storable price, {@code 9999999999.99}. */
    public static final BigDecimal MAX_PRICE = CatalogRules.MAX_PRICE;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "flash_sale_id", nullable = false, updatable = false)
    private FlashSale flashSale;

    @Column(name = "name", nullable = false, length = NAME_MAX_LENGTH)
    private String name;

    @Column(name = "description", columnDefinition = "TEXT")
    private String description;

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
    protected SaleProduct() {
    }

    /**
     * Creates a product of a draft flash sale.
     *
     * @param flashSale        the flash sale this product belongs to; must be a draft
     * @param name             non-blank; surrounding whitespace is stripped; at most {@value #NAME_MAX_LENGTH}
     *                         characters after stripping
     * @param description      {@code null}, or non-blank and at most {@value #DESCRIPTION_MAX_LENGTH} characters
     * @param price            non-negative, at most two decimal places, at most {@code 9999999999.99}
     * @param sellableQuantity positive number of units the organiser wants to sell
     * @param perUserLimit     positive maximum quantity one customer may hold or buy of this product
     * @param now              current time from the injected UTC {@code Clock}
     * @throws ConflictException        {@code INVALID_STATE_TRANSITION} if the flash sale is not a draft
     * @throws IllegalArgumentException if any other rule above is violated
     */
    public SaleProduct(FlashSale flashSale, String name, String description, BigDecimal price, int sellableQuantity,
            int perUserLimit, Instant now) {
        requireNonNull(flashSale, "flashSale").requireDraft();
        String validName = requireText(name == null ? null : name.strip(), "name", NAME_MAX_LENGTH);
        if (description != null) {
            requireText(description, "description", DESCRIPTION_MAX_LENGTH);
        }
        BigDecimal validPrice = requirePrice(price);
        requirePositive(sellableQuantity, "sellableQuantity");
        requirePositive(perUserLimit, "perUserLimit");
        Instant created = toStoredPrecision(requireNonNull(now, "now"));

        this.flashSale = flashSale;
        this.name = validName;
        this.description = description;
        this.price = validPrice;
        this.sellableQuantity = sellableQuantity;
        this.perUserLimit = perUserLimit;
        this.createdAt = created;
        this.updatedAt = created;
    }

    public Long getId() {
        return id;
    }

    /** The owning flash sale; a lazy proxy when loaded from the database (its {@code getId()} needs no query). */
    public FlashSale getFlashSale() {
        return flashSale;
    }

    public String getName() {
        return name;
    }

    /** May be {@code null} (no description). */
    public String getDescription() {
        return description;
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
        return "SaleProduct[id=" + id + ", name=" + name + "]";
    }
}
