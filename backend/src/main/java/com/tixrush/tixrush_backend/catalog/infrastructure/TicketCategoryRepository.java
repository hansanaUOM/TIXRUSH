package com.tixrush.tixrush_backend.catalog.infrastructure;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.tixrush.tixrush_backend.catalog.domain.TicketCategory;

/**
 * Persistence for {@link TicketCategory}. Internal to the catalog module (decision D-03).
 *
 * <p>Name uniqueness within an event is enforced by the database ({@value #NAME_UNIQUE_CONSTRAINT},
 * case-insensitive): code that inserts or renames categories must handle the resulting duplicate-key failure (MySQL
 * error 1062 naming that constraint; see {@code shared.persistence.UniqueConstraintViolations}); a "does it exist?"
 * pre-check alone is racy under concurrent requests.
 */
public interface TicketCategoryRepository extends JpaRepository<TicketCategory, Long> {

    /** Unique key on {@code ticket_categories (event_id, name)} ({@code V3__create_events_and_ticket_categories.sql}). */
    String NAME_UNIQUE_CONSTRAINT = "uk_ticket_categories_event_name";

    /**
     * All categories of one event, oldest first (an event has few categories, so no pagination); served by the
     * leftmost column of {@value #NAME_UNIQUE_CONSTRAINT}. One query per event, never one per category.
     */
    List<TicketCategory> findByEventIdOrderByIdAsc(long eventId);

    /**
     * A category only if it belongs to the given event (T023). The event is part of the query, so a category of
     * another event (possibly another organiser's) is indistinguishable from a missing one. Callers check that the
     * event itself is the caller's first.
     */
    Optional<TicketCategory> findByIdAndEventId(long id, long eventId);

    /**
     * The categories of several events in <b>one</b> query (T029 public catalogue: all categories of a page of events,
     * never one query per event), ordered by event and then by category id.
     */
    List<TicketCategory> findByEventIdInOrderByEventIdAscIdAsc(Collection<Long> eventIds);
}
