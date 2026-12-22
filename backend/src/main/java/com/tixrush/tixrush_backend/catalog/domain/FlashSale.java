package com.tixrush.tixrush_backend.catalog.domain;

import static com.tixrush.tixrush_backend.catalog.domain.CatalogRules.requireNonNull;
import static com.tixrush.tixrush_backend.catalog.domain.CatalogRules.requirePublishableSaleWindow;
import static com.tixrush.tixrush_backend.catalog.domain.CatalogRules.requireSaleWindow;
import static com.tixrush.tixrush_backend.catalog.domain.CatalogRules.requireText;
import static com.tixrush.tixrush_backend.catalog.domain.CatalogRules.toStoredPrecision;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import com.tixrush.tixrush_backend.shared.error.BusinessException;
import com.tixrush.tixrush_backend.shared.error.ConflictException;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;

/**
 * A time-limited flash sale owned by one organiser (Q-05), with one or more {@link SaleProduct}s (table
 * {@code flash_sales}, Flyway {@code V4__create_flash_sales_and_sale_products.sql}).
 *
 * <p>Invariants (enforced here and again by the database): organiser id, title, both sale times and the status are
 * set; the title is non-blank and fits its column; the description is absent or non-blank and at most
 * {@value #DESCRIPTION_MAX_LENGTH} characters; the sale ends strictly after it starts
 * ({@code ck_flash_sales_sale_window}, compared at the stored precision); {@code updatedAt} is never before
 * {@code createdAt}.
 *
 * <p>Failures follow {@link Event}: a broken sale window is a {@link BusinessException} with
 * {@link ErrorCode#INVALID_SALE_CONFIGURATION} (400) and the same detail as for events (one shared rule); missing values
 * or invalid text are programming errors ({@link IllegalArgumentException}), because the API's request validation
 * (T025) rejects them first.
 *
 * <p>The organiser is referenced by id only (decision D-03; foreign key {@code fk_flash_sales_organiser}); it never
 * changes. A new flash sale is always {@link FlashSaleStatus#DRAFT}; only a draft can be edited ({@link #updateDraft},
 * T025). The only status changes are {@link #publish} (DRAFT → PUBLISHED) and {@link #cancel} (DRAFT/PUBLISHED →
 * CANCELLED), T028; there is no general status setter. Times are UTC instants
 * truncated to microseconds; "now" comes from the injected {@link java.time.Clock} (decision D-11). Never exposed
 * through the API (decision D-04).
 */
@Entity
@Table(name = "flash_sales")
public class FlashSale {

    /** Column length of {@code flash_sales.title}. */
    public static final int TITLE_MAX_LENGTH = 200;

    /** Maximum length of {@code flash_sales.description} ({@code ck_flash_sales_description_valid}). */
    public static final int DESCRIPTION_MAX_LENGTH = 5000;

    static final String SALE_WINDOW_DETAIL = CatalogRules.SALE_WINDOW_DETAIL;
    static final String NOT_DRAFT_DETAIL = "Only draft flash sales can be edited.";
    static final String PUBLISH_NOT_DRAFT_DETAIL = "Only draft flash sales can be published.";
    static final String NO_PRODUCTS_DETAIL = "Add at least one product before publishing the flash sale.";
    static final String SALE_ALREADY_ENDED_DETAIL = CatalogRules.SALE_ALREADY_ENDED_DETAIL;
    static final String ALREADY_CANCELLED_DETAIL = "This flash sale is already cancelled.";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "organiser_id", nullable = false, updatable = false)
    private Long organiserId;

    @Column(name = "title", nullable = false, length = TITLE_MAX_LENGTH)
    private String title;

    @Column(name = "description", columnDefinition = "TEXT")
    private String description;

    @Column(name = "sale_starts_at", nullable = false)
    private Instant saleStartsAt;

    @Column(name = "sale_ends_at", nullable = false)
    private Instant saleEndsAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private FlashSaleStatus status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** For JPA only. */
    protected FlashSale() {
    }

    /**
     * Creates a new {@link FlashSaleStatus#DRAFT DRAFT} flash sale.
     *
     * @param organiserId  id of the organising user (positive)
     * @param title        non-blank, at most {@value #TITLE_MAX_LENGTH} characters
     * @param description  {@code null}, or non-blank and at most {@value #DESCRIPTION_MAX_LENGTH} characters
     * @param saleStartsAt when the sale opens
     * @param saleEndsAt   when the sale closes; strictly after {@code saleStartsAt}
     * @param now          current time from the injected UTC {@code Clock}
     * @throws BusinessException        {@code INVALID_SALE_CONFIGURATION} if the sale does not end after it starts
     * @throws IllegalArgumentException if any other rule above is violated
     */
    public FlashSale(Long organiserId, String title, String description, Instant saleStartsAt, Instant saleEndsAt,
            Instant now) {
        requireNonNull(organiserId, "organiserId");
        if (organiserId <= 0) {
            throw new IllegalArgumentException("organiserId must be positive");
        }
        Details details = Details.validate(title, description, saleStartsAt, saleEndsAt);
        this.organiserId = organiserId;
        this.status = FlashSaleStatus.DRAFT;
        this.createdAt = toStoredPrecision(requireNonNull(now, "now"));
        apply(details, this.createdAt);
    }

    /**
     * Replaces all editable details of a draft flash sale (PUT semantics, T025), like {@link Event#updateDraft}.
     * Organiser, status and creation time never change. Everything is validated before any field changes, so a
     * rejected edit leaves the flash sale untouched.
     *
     * @param now current time from the injected UTC {@code Clock}; must not be before {@link #getCreatedAt()}
     * @throws ConflictException        {@code INVALID_STATE_TRANSITION} if the flash sale is not a draft
     * @throws BusinessException        {@code INVALID_SALE_CONFIGURATION} if the sale does not end after it starts
     * @throws IllegalArgumentException for the other rules of the constructor, or an invalid {@code now}
     */
    public void updateDraft(String title, String description, Instant saleStartsAt, Instant saleEndsAt,
            Instant now) {
        requireDraft();
        Details details = Details.validate(title, description, saleStartsAt, saleEndsAt);
        Instant updated = toStoredPrecision(requireNonNull(now, "now"));
        if (updated.isBefore(createdAt)) {
            throw new IllegalArgumentException("now must not be before createdAt");
        }
        apply(details, updated);
    }

    /**
     * The draft-only rule for every change to a flash sale's editable content: its details ({@link #updateDraft}), its
     * deletion and its products (created, edited and removed only while the flash sale is a draft; {@link SaleProduct},
     * T025). Same contract as {@link Event#requireDraft()}: callers acting on a persisted flash sale must hold its row
     * lock (owner-scoped {@code SELECT ... FOR UPDATE}) until they commit.
     *
     * @throws ConflictException {@code INVALID_STATE_TRANSITION} (409) if the flash sale is not a draft
     */
    public void requireDraft() {
        if (status != FlashSaleStatus.DRAFT) {
            throw new ConflictException(ErrorCode.INVALID_STATE_TRANSITION, NOT_DRAFT_DETAIL);
        }
    }

    /**
     * DRAFT → PUBLISHED (T028), the flash-sale counterpart of {@link Event#publish}. Checked in this order: the flash
     * sale is a draft ({@code 409}); it has at least one product; its sale window is consistent and ends strictly after
     * {@code now} (the sale may already have started). The caller must hold the row lock, count the products under it
     * and create their inventory pools in the same transaction ({@code FlashSaleLifecycleService}).
     *
     * @param productCount number of the flash sale's products, read under the row lock
     * @param now          current time from the injected UTC {@code Clock}; not before {@link #getCreatedAt()}
     * @throws ConflictException        {@code INVALID_STATE_TRANSITION} if the flash sale is not a draft
     * @throws BusinessException        {@code INVALID_SALE_CONFIGURATION} if there is no product, the sale window is
     *                                  inconsistent or the sale has already ended
     * @throws IllegalArgumentException for a negative count or an invalid {@code now}
     */
    public void publish(int productCount, Instant now) {
        if (productCount < 0) {
            throw new IllegalArgumentException("productCount must not be negative");
        }
        Instant at = transitionTime(now);
        if (status != FlashSaleStatus.DRAFT) {
            throw new ConflictException(ErrorCode.INVALID_STATE_TRANSITION, PUBLISH_NOT_DRAFT_DETAIL);
        }
        if (productCount == 0) {
            throw new BusinessException(ErrorCode.INVALID_SALE_CONFIGURATION, NO_PRODUCTS_DETAIL);
        }
        requirePublishableSaleWindow(saleStartsAt, saleEndsAt, at);
        this.status = FlashSaleStatus.PUBLISHED;
        this.updatedAt = at;
    }

    /**
     * DRAFT or PUBLISHED → CANCELLED (T028), as {@link Event#cancel}: allowed whatever has been sold (Q-07); nothing is
     * refunded and reservations/orders are not touched. The caller must hold the row lock and close the products'
     * pools in the same transaction if the flash sale was published.
     *
     * @param now current time from the injected UTC {@code Clock}; not before {@link #getCreatedAt()}
     * @return the status before, so the caller knows whether pools exist to close
     * @throws ConflictException {@code INVALID_STATE_TRANSITION} if the flash sale is already cancelled
     */
    public FlashSaleStatus cancel(Instant now) {
        Instant at = transitionTime(now);
        if (status == FlashSaleStatus.CANCELLED) {
            throw new ConflictException(ErrorCode.INVALID_STATE_TRANSITION, ALREADY_CANCELLED_DETAIL);
        }
        FlashSaleStatus previous = status;
        this.status = FlashSaleStatus.CANCELLED;
        this.updatedAt = at;
        return previous;
    }

    private Instant transitionTime(Instant now) {
        Instant at = toStoredPrecision(requireNonNull(now, "now"));
        if (at.isBefore(createdAt)) {
            throw new IllegalArgumentException("now must not be before createdAt");
        }
        return at;
    }

    private void apply(Details details, Instant updated) {
        this.title = details.title();
        this.description = details.description();
        this.saleStartsAt = details.saleStartsAt();
        this.saleEndsAt = details.saleEndsAt();
        this.updatedAt = updated;
    }

    /** The editable details, validated and with times truncated to the stored precision. */
    private record Details(String title, String description, Instant saleStartsAt, Instant saleEndsAt) {

        static Details validate(String title, String description, Instant saleStartsAt, Instant saleEndsAt) {
            requireText(title, "title", TITLE_MAX_LENGTH);
            if (description != null) {
                requireText(description, "description", DESCRIPTION_MAX_LENGTH);
            }
            Instant saleStart = toStoredPrecision(requireNonNull(saleStartsAt, "saleStartsAt"));
            Instant saleEnd = toStoredPrecision(requireNonNull(saleEndsAt, "saleEndsAt"));
            requireSaleWindow(saleStart, saleEnd);
            return new Details(title, description, saleStart, saleEnd);
        }
    }

    public Long getId() {
        return id;
    }

    public Long getOrganiserId() {
        return organiserId;
    }

    public String getTitle() {
        return title;
    }

    /** May be {@code null} (no description). */
    public String getDescription() {
        return description;
    }

    public Instant getSaleStartsAt() {
        return saleStartsAt;
    }

    public Instant getSaleEndsAt() {
        return saleEndsAt;
    }

    public FlashSaleStatus getStatus() {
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
        return "FlashSale[id=" + id + ", organiserId=" + organiserId + ", status=" + status + "]";
    }
}
