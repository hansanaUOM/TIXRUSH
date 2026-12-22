package com.tixrush.tixrush_backend.catalog.infrastructure;

import java.time.Instant;
import java.util.Collection;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.tixrush.tixrush_backend.catalog.domain.Event;
import com.tixrush.tixrush_backend.catalog.domain.EventStatus;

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

    /** {@link #findPublicPage} filter value meaning "every published event". */
    String ANY_SALE_STATUS = "ANY";

    /**
     * One page of the public catalogue (T029): PUBLISHED events only, oldest first (ascending id), paginated and counted
     * by MySQL, optionally filtered by the <b>derived</b> sale status, evaluated in SQL with the rules of
     * {@code SaleStatus.derive} at {@code now}:
     * {@code UPCOMING} {@code now < sale_starts_at}; {@code ENDED} {@code now >= sale_ends_at}; within the window
     * {@code ON_SALE} if at least one of the event's categories has an ACTIVE {@code TICKET_CATEGORY} pool with
     * {@code available_quantity > 0}, else {@code SOLD_OUT} (a missing pool counts as no stock, like the read path).
     *
     * <p>The stock test is a read-only {@code EXISTS} over the inventory module's {@code inventory_pools} table (plan
     * decision D-26): the only way to filter and paginate by stock in the database. It never writes and catalog code
     * never uses inventory's entities or repository.
     *
     * @param saleStatus {@value #ANY_SALE_STATUS}, {@code UPCOMING}, {@code ON_SALE}, {@code SOLD_OUT} or {@code ENDED}
     * @param now        current time, truncated to microseconds (UTC)
     * @param pageable   unsorted page request (the order is fixed)
     */
    @Query(value = """
            SELECT e.* FROM events e
            WHERE e.status = 'PUBLISHED'
              AND (:saleStatus = 'ANY'
                OR (:saleStatus = 'UPCOMING' AND e.sale_starts_at > :now)
                OR (:saleStatus = 'ENDED' AND e.sale_ends_at <= :now)
                OR (:saleStatus IN ('ON_SALE', 'SOLD_OUT') AND e.sale_starts_at <= :now AND e.sale_ends_at > :now
                    AND (:saleStatus = 'ON_SALE') = EXISTS (
                        SELECT 1 FROM ticket_categories c
                        JOIN inventory_pools p ON p.source_type = 'TICKET_CATEGORY' AND p.source_id = c.id
                        WHERE c.event_id = e.id AND p.status = 'ACTIVE' AND p.available_quantity > 0)))
            ORDER BY e.id""",
            countQuery = """
            SELECT COUNT(*) FROM events e
            WHERE e.status = 'PUBLISHED'
              AND (:saleStatus = 'ANY'
                OR (:saleStatus = 'UPCOMING' AND e.sale_starts_at > :now)
                OR (:saleStatus = 'ENDED' AND e.sale_ends_at <= :now)
                OR (:saleStatus IN ('ON_SALE', 'SOLD_OUT') AND e.sale_starts_at <= :now AND e.sale_ends_at > :now
                    AND (:saleStatus = 'ON_SALE') = EXISTS (
                        SELECT 1 FROM ticket_categories c
                        JOIN inventory_pools p ON p.source_type = 'TICKET_CATEGORY' AND p.source_id = c.id
                        WHERE c.event_id = e.id AND p.status = 'ACTIVE' AND p.available_quantity > 0)))""",
            nativeQuery = true)
    Page<Event> findPublicPage(@Param("saleStatus") String saleStatus, @Param("now") Instant now, Pageable pageable);

    /**
     * An event only if its lifecycle status is one of {@code statuses} (T029 public detail: PUBLISHED or CANCELLED, so
     * a draft is indistinguishable from a missing event).
     */
    Optional<Event> findByIdAndStatusIn(long id, Collection<EventStatus> statuses);
}
