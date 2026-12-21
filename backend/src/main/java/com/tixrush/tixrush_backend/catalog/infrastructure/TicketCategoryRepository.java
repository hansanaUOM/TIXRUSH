package com.tixrush.tixrush_backend.catalog.infrastructure;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.tixrush.tixrush_backend.catalog.domain.TicketCategory;

/**
 * Persistence for {@link TicketCategory}. Internal to the catalog module (decision D-03).
 *
 * <p>Name uniqueness within an event is enforced by the database ({@code uk_ticket_categories_event_name},
 * case-insensitive): code that inserts or renames categories must handle the resulting duplicate-key failure (MySQL
 * error 1062 naming that constraint); a "does it exist?" pre-check alone is racy under concurrent requests.
 */
public interface TicketCategoryRepository extends JpaRepository<TicketCategory, Long> {

    /**
     * All categories of one event, oldest first (an event has few categories, so no pagination); served by the
     * leftmost column of {@code uk_ticket_categories_event_name}.
     */
    List<TicketCategory> findByEventIdOrderByIdAsc(long eventId);
}
