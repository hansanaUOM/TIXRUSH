package com.tixrush.tixrush_backend.catalog.domain;

import static com.tixrush.tixrush_backend.catalog.domain.CatalogRules.requireNonNull;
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
 * An event organised by one organiser (table {@code events}, Flyway {@code V3__create_events_and_ticket_categories.sql}).
 *
 * <p>Invariants (enforced here; all but the event-start rule also by the database): organiser id, title, venue, all
 * three times and the status are set; title and venue are non-blank and fit their columns; the description is absent
 * or non-blank and at most {@value #DESCRIPTION_MAX_LENGTH} characters; {@code updatedAt} is never before
 * {@code createdAt}; and the <b>schedule</b> rules:
 * <ul>
 *   <li>the sale ends strictly after it starts ({@code ck_events_sale_window});</li>
 *   <li>the event starts strictly after the sale starts (T022; an application rule, no CHECK constraint).</li>
 * </ul>
 * Times are compared at the stored precision (microseconds).
 *
 * <p>Two kinds of failure: a broken schedule is a client-correctable business error, a
 * {@link BusinessException} with {@link ErrorCode#INVALID_SALE_CONFIGURATION} (400); missing values or text that is
 * blank or too long are programming errors ({@link IllegalArgumentException}), because the API's request validation
 * rejects them first. Editing a non-draft event is a {@link ConflictException} with
 * {@link ErrorCode#INVALID_STATE_TRANSITION} (409).
 *
 * <p>The organiser is referenced by id only. The {@code users} table belongs to the identity module, and catalog never
 * uses identity's entities (decision D-03); the foreign key {@code fk_events_organiser} guarantees the user exists.
 * Ownership is checked by the application service through owner-scoped queries; the organiser id never changes.
 *
 * <p>A new event is always {@link EventStatus#DRAFT}; only a draft can be edited ({@link #updateDraft}). The
 * publish/cancel transitions are added by T027. Times are UTC instants truncated to microseconds; "now" comes from the
 * injected {@link java.time.Clock} (decision D-11). Never exposed through the API (decision D-04).
 */
@Entity
@Table(name = "events")
public class Event {

    /** Column length of {@code events.title}. */
    public static final int TITLE_MAX_LENGTH = 200;

    /** Maximum length of {@code events.description} ({@code ck_events_description_valid}). */
    public static final int DESCRIPTION_MAX_LENGTH = 5000;

    /** Column length of {@code events.venue}. */
    public static final int VENUE_MAX_LENGTH = 200;

    static final String SALE_WINDOW_DETAIL = "The sale must end after it starts (saleEndsAt after saleStartsAt).";
    static final String EVENT_START_DETAIL = "The event must start after the sale starts (eventStartsAt after "
            + "saleStartsAt).";
    static final String NOT_DRAFT_DETAIL = "Only draft events can be edited.";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "organiser_id", nullable = false, updatable = false)
    private Long organiserId;

    @Column(name = "title", nullable = false, length = TITLE_MAX_LENGTH)
    private String title;

    @Column(name = "description", columnDefinition = "TEXT")
    private String description;

    @Column(name = "venue", nullable = false, length = VENUE_MAX_LENGTH)
    private String venue;

    @Column(name = "event_starts_at", nullable = false)
    private Instant eventStartsAt;

    @Column(name = "sale_starts_at", nullable = false)
    private Instant saleStartsAt;

    @Column(name = "sale_ends_at", nullable = false)
    private Instant saleEndsAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private EventStatus status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** For JPA only. */
    protected Event() {
    }

    /**
     * Creates a new {@link EventStatus#DRAFT DRAFT} event.
     *
     * @param organiserId   id of the organising user (positive)
     * @param title         non-blank, at most {@value #TITLE_MAX_LENGTH} characters
     * @param description   {@code null}, or non-blank and at most {@value #DESCRIPTION_MAX_LENGTH} characters
     * @param venue         non-blank, at most {@value #VENUE_MAX_LENGTH} characters
     * @param eventStartsAt when the event itself starts; strictly after {@code saleStartsAt}
     * @param saleStartsAt  when ticket sales open
     * @param saleEndsAt    when ticket sales close; strictly after {@code saleStartsAt}
     * @param now           current time from the injected UTC {@code Clock}
     * @throws BusinessException        {@code INVALID_SALE_CONFIGURATION} if a schedule rule is violated
     * @throws IllegalArgumentException if any other rule above is violated
     */
    public Event(Long organiserId, String title, String description, String venue, Instant eventStartsAt,
            Instant saleStartsAt, Instant saleEndsAt, Instant now) {
        requireNonNull(organiserId, "organiserId");
        if (organiserId <= 0) {
            throw new IllegalArgumentException("organiserId must be positive");
        }
        Details details = Details.validate(title, description, venue, eventStartsAt, saleStartsAt, saleEndsAt);
        this.organiserId = organiserId;
        this.status = EventStatus.DRAFT;
        this.createdAt = toStoredPrecision(requireNonNull(now, "now"));
        apply(details, this.createdAt);
    }

    /**
     * Replaces all editable details of a draft event (PUT semantics, T022). Organiser, status and creation time never
     * change. Everything is validated before any field changes, so a rejected edit leaves the event untouched.
     *
     * @param now current time from the injected UTC {@code Clock}; must not be before {@link #getCreatedAt()}
     * @throws ConflictException        {@code INVALID_STATE_TRANSITION} if the event is not a draft
     * @throws BusinessException        {@code INVALID_SALE_CONFIGURATION} if a schedule rule is violated
     * @throws IllegalArgumentException for the other rules of the constructor, or an invalid {@code now}
     */
    public void updateDraft(String title, String description, String venue, Instant eventStartsAt,
            Instant saleStartsAt, Instant saleEndsAt, Instant now) {
        requireDraft();
        Details details = Details.validate(title, description, venue, eventStartsAt, saleStartsAt, saleEndsAt);
        Instant updated = toStoredPrecision(requireNonNull(now, "now"));
        if (updated.isBefore(createdAt)) {
            throw new IllegalArgumentException("now must not be before createdAt");
        }
        apply(details, updated);
    }

    /**
     * The draft-only rule shared by every change to an event's editable content: its details ({@link #updateDraft})
     * and its ticket categories (created, edited and removed only while the event is a draft; T023).
     *
     * <p>Callers that act on a persisted event must hold its row lock (owner-scoped {@code SELECT ... FOR UPDATE}) for
     * the whole transaction, so the status checked here cannot change before they commit.
     *
     * @throws ConflictException {@code INVALID_STATE_TRANSITION} (409) if the event is not a draft
     */
    public void requireDraft() {
        if (status != EventStatus.DRAFT) {
            throw new ConflictException(ErrorCode.INVALID_STATE_TRANSITION, NOT_DRAFT_DETAIL);
        }
    }

    private void apply(Details details, Instant updated) {
        this.title = details.title();
        this.description = details.description();
        this.venue = details.venue();
        this.eventStartsAt = details.eventStartsAt();
        this.saleStartsAt = details.saleStartsAt();
        this.saleEndsAt = details.saleEndsAt();
        this.updatedAt = updated;
    }

    /** The editable details, validated and with times truncated to the stored precision. */
    private record Details(String title, String description, String venue, Instant eventStartsAt,
            Instant saleStartsAt, Instant saleEndsAt) {

        static Details validate(String title, String description, String venue, Instant eventStartsAt,
                Instant saleStartsAt, Instant saleEndsAt) {
            requireText(title, "title", TITLE_MAX_LENGTH);
            if (description != null) {
                requireText(description, "description", DESCRIPTION_MAX_LENGTH);
            }
            requireText(venue, "venue", VENUE_MAX_LENGTH);
            Instant eventStart = toStoredPrecision(requireNonNull(eventStartsAt, "eventStartsAt"));
            Instant saleStart = toStoredPrecision(requireNonNull(saleStartsAt, "saleStartsAt"));
            Instant saleEnd = toStoredPrecision(requireNonNull(saleEndsAt, "saleEndsAt"));
            if (!saleEnd.isAfter(saleStart)) {
                throw new BusinessException(ErrorCode.INVALID_SALE_CONFIGURATION, SALE_WINDOW_DETAIL);
            }
            if (!eventStart.isAfter(saleStart)) {
                throw new BusinessException(ErrorCode.INVALID_SALE_CONFIGURATION, EVENT_START_DETAIL);
            }
            return new Details(title, description, venue, eventStart, saleStart, saleEnd);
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

    public String getVenue() {
        return venue;
    }

    public Instant getEventStartsAt() {
        return eventStartsAt;
    }

    public Instant getSaleStartsAt() {
        return saleStartsAt;
    }

    public Instant getSaleEndsAt() {
        return saleEndsAt;
    }

    public EventStatus getStatus() {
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
        return "Event[id=" + id + ", organiserId=" + organiserId + ", status=" + status + "]";
    }
}
