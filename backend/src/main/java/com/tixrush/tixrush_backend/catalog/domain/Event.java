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

/**
 * An event organised by one organiser (table {@code events}, Flyway {@code V3__create_events_and_ticket_categories.sql}).
 *
 * <p>Invariants (enforced here and again by the database): organiser id, title, venue, all three times and the status
 * are set; title and venue are non-blank and fit their columns; the description is absent or non-blank and at most
 * {@value #DESCRIPTION_MAX_LENGTH} characters; the sale ends strictly after it starts ({@code ck_events_sale_window});
 * {@code updatedAt} is never before {@code createdAt}.
 *
 * <p>The organiser is referenced by id only. The {@code users} table belongs to the identity module, and catalog never
 * uses identity's entities (decision D-03); the foreign key {@code fk_events_organiser} guarantees the user exists.
 * Checking that the user is an organiser, and ownership of the event, is the application's job (T022).
 *
 * <p>A new event is always {@link EventStatus#DRAFT}. Editing (T022) and the publish/cancel transitions (T027) are added
 * by those tasks; until then the entity has no mutators. Times are UTC instants truncated to microseconds; the creation
 * time comes from the injected {@link java.time.Clock} (decision D-11). Never exposed through the API (decision D-04).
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
     * @param eventStartsAt when the event itself starts
     * @param saleStartsAt  when ticket sales open
     * @param saleEndsAt    when ticket sales close; strictly after {@code saleStartsAt} (after truncation to
     *                      microseconds, the stored precision)
     * @param now           current time from the injected UTC {@code Clock}
     * @throws IllegalArgumentException if any rule above is violated
     */
    public Event(Long organiserId, String title, String description, String venue, Instant eventStartsAt,
            Instant saleStartsAt, Instant saleEndsAt, Instant now) {
        requireNonNull(organiserId, "organiserId");
        if (organiserId <= 0) {
            throw new IllegalArgumentException("organiserId must be positive");
        }
        Instant saleStart = toStoredPrecision(requireNonNull(saleStartsAt, "saleStartsAt"));
        Instant saleEnd = toStoredPrecision(requireNonNull(saleEndsAt, "saleEndsAt"));
        if (!saleEnd.isAfter(saleStart)) {
            throw new IllegalArgumentException("saleEndsAt must be after saleStartsAt");
        }
        if (description != null) {
            requireText(description, "description", DESCRIPTION_MAX_LENGTH);
        }
        this.organiserId = organiserId;
        this.title = requireText(title, "title", TITLE_MAX_LENGTH);
        this.description = description;
        this.venue = requireText(venue, "venue", VENUE_MAX_LENGTH);
        this.eventStartsAt = toStoredPrecision(requireNonNull(eventStartsAt, "eventStartsAt"));
        this.saleStartsAt = saleStart;
        this.saleEndsAt = saleEnd;
        this.status = EventStatus.DRAFT;
        this.createdAt = toStoredPrecision(requireNonNull(now, "now"));
        this.updatedAt = this.createdAt;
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
