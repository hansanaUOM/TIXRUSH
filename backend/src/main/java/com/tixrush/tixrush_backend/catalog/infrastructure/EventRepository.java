package com.tixrush.tixrush_backend.catalog.infrastructure;

import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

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
     * Like {@link #findByIdAndOrganiserId}, and locks the row until the transaction ends ({@code SELECT ... FOR
     * UPDATE}); requires an active transaction. Used for edits (T022): Hibernate writes every column on update, so
     * without the lock an edit that read a DRAFT event could write {@code status = 'DRAFT'} back over a concurrent
     * publish or cancel (T027), and concurrent edits could interleave. With it, edits and lifecycle changes of one event
     * are serialised and each sees the committed status.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT e FROM Event e WHERE e.id = :id AND e.organiserId = :organiserId")
    Optional<Event> findByIdAndOrganiserIdForUpdate(@Param("id") long id, @Param("organiserId") long organiserId);

    /**
     * One organiser's events, paginated by MySQL in a deterministic order (oldest first, decision D-04 / plan §5.1);
     * served by {@code idx_events_organiser_id}. The pageable's sort is combined with the fixed order, so callers
     * should pass an unsorted pageable.
     */
    Page<Event> findByOrganiserIdOrderByIdAsc(long organiserId, Pageable pageable);
}
