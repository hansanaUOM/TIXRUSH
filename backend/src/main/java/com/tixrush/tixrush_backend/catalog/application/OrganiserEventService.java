package com.tixrush.tixrush_backend.catalog.application;

import java.time.Clock;
import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tixrush.tixrush_backend.catalog.domain.Event;
import com.tixrush.tixrush_backend.catalog.infrastructure.EventRepository;
import com.tixrush.tixrush_backend.catalog.infrastructure.TicketCategoryRepository;
import com.tixrush.tixrush_backend.shared.error.NotFoundException;

/**
 * Organiser event drafts (T022, FR-05/06/09): create, list, view and edit the caller's own events.
 *
 * <p>Callers are already authorised as {@code ORGANISER} by the URL rule on {@code /api/v1/organiser/**}; the
 * {@code organiserId} passed in is always the authenticated user ({@code CurrentUser}), never client input. This class
 * enforces <b>ownership</b>: every lookup is owner-scoped in the query itself
 * ({@link EventRepository#findByIdAndOrganiserId}), so an event of another organiser and a missing event produce the
 * same {@code 404 NOT_FOUND} with the same message, and nothing reveals that the other event exists.
 *
 * <p>Business rules live in {@link Event}: new events are DRAFT; the schedule must be consistent
 * ({@code 400 INVALID_SALE_CONFIGURATION}); only drafts can be edited ({@code 409 INVALID_STATE_TRANSITION}). Each
 * operation is one short transaction; edits lock the event row first
 * ({@link EventRepository#findByIdAndOrganiserIdForUpdate}).
 */
@Service
public class OrganiserEventService {

    static final String EVENT_NOT_FOUND_DETAIL = "Event not found.";

    private static final Logger log = LoggerFactory.getLogger(OrganiserEventService.class);

    private final EventRepository eventRepository;
    private final TicketCategoryRepository categoryRepository;
    private final Clock clock;

    public OrganiserEventService(EventRepository eventRepository, TicketCategoryRepository categoryRepository,
            Clock clock) {
        this.eventRepository = eventRepository;
        this.categoryRepository = categoryRepository;
        this.clock = clock;
    }

    /** Creates a DRAFT event owned by {@code organiserId}. */
    @Transactional
    public EventDetails create(long organiserId, EventDraft draft) {
        Event event = eventRepository.save(new Event(organiserId, draft.title(), draft.description(), draft.venue(),
                draft.eventStartsAt(), draft.saleStartsAt(), draft.saleEndsAt(), Instant.now(clock)));
        log.info("Event id={} created by organiser id={}", event.getId(), organiserId);
        return EventDetails.from(event);
    }

    /**
     * The organiser's own events, paginated by the database, oldest first.
     *
     * @param page 0-based page number (validated by the caller)
     * @param size page size (validated by the caller)
     */
    @Transactional(readOnly = true)
    public Page<EventDetails> list(long organiserId, int page, int size) {
        return eventRepository.findByOrganiserIdOrderByIdAsc(organiserId, PageRequest.of(page, size))
                .map(EventDetails::from);
    }

    /**
     * One of the organiser's own events with its ticket categories (event detail; categories since T023, oldest
     * first); {@code 404} if missing or owned by someone else. Two queries in one read-only transaction: the event, then
     * its categories by event id (no per-category queries).
     */
    @Transactional(readOnly = true)
    public EventWithTicketCategories get(long organiserId, long eventId) {
        Event event = eventRepository.findByIdAndOrganiserId(eventId, organiserId)
                .orElseThrow(OrganiserEventService::notFound);
        return new EventWithTicketCategories(EventDetails.from(event),
                categoryRepository.findByEventIdOrderByIdAsc(eventId).stream().map(TicketCategoryDetails::from)
                        .toList());
    }

    /**
     * Replaces the editable details of one of the organiser's own DRAFT events. Ownership is checked before the status,
     * so another organiser's event is a {@code 404} whatever its status.
     */
    @Transactional
    public EventDetails update(long organiserId, long eventId, EventDraft draft) {
        Event event = eventRepository.findByIdAndOrganiserIdForUpdate(eventId, organiserId)
                .orElseThrow(OrganiserEventService::notFound);
        event.updateDraft(draft.title(), draft.description(), draft.venue(), draft.eventStartsAt(),
                draft.saleStartsAt(), draft.saleEndsAt(), Instant.now(clock));
        eventRepository.flush();
        log.info("Event id={} updated by organiser id={}", eventId, organiserId);
        return EventDetails.from(event);
    }

    private static NotFoundException notFound() {
        return new NotFoundException(EVENT_NOT_FOUND_DETAIL);
    }
}
