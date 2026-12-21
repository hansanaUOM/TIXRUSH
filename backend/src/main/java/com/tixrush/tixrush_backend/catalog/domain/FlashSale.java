package com.tixrush.tixrush_backend.catalog.domain;

import static com.tixrush.tixrush_backend.catalog.domain.CatalogRules.requireNonNull;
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
 * T025). The publish/cancel transitions are added by T028. Times are UTC instants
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
