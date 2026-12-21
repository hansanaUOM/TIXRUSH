package com.tixrush.tixrush_backend.catalog.infrastructure;

import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import com.tixrush.tixrush_backend.catalog.domain.Event;

/**
 * Persistence for {@link Event}. Internal to the catalog module: other modules use catalog's application services,
 * never this repository (decision D-03).
 */
public interface EventRepository extends JpaRepository<Event, Long> {

    /**
     * An event only if it belongs to the given organiser. Ownership is part of the query, so a caller cannot forget the
     * check, and an event of another organiser is indistinguishable from a missing one (T022: 404, existence not
     * revealed).
     */
    Optional<Event> findByIdAndOrganiserId(long id, long organiserId);

    /**
     * One organiser's events, paginated by MySQL in a deterministic order (oldest first, decision D-04 / plan §5.1);
     * served by {@code idx_events_organiser_id}. The pageable's sort is combined with the fixed order, so callers
     * should pass an unsorted pageable.
     */
    Page<Event> findByOrganiserIdOrderByIdAsc(long organiserId, Pageable pageable);
}
