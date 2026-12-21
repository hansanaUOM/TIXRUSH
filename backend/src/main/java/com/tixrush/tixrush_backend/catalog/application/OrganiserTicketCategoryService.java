package com.tixrush.tixrush_backend.catalog.application;

import java.time.Clock;
import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tixrush.tixrush_backend.catalog.domain.Event;
import com.tixrush.tixrush_backend.catalog.domain.TicketCategory;
import com.tixrush.tixrush_backend.catalog.infrastructure.EventRepository;
import com.tixrush.tixrush_backend.catalog.infrastructure.TicketCategoryRepository;
import com.tixrush.tixrush_backend.shared.error.ConflictException;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;
import com.tixrush.tixrush_backend.shared.error.NotFoundException;
import com.tixrush.tixrush_backend.shared.persistence.UniqueConstraintViolations;

/**
 * Ticket categories of an organiser's draft event (T023, FR-06/07): create, replace and delete.
 *
 * <p>Callers are authorised as {@code ORGANISER} by the URL rule; {@code organiserId} is always the authenticated user.
 * Every operation is one short transaction that follows the same steps:
 * <ol>
 *   <li><b>Lock the owned parent event</b> with {@link EventRepository#findByIdAndOrganiserIdForUpdate} (owner-scoped
 *       {@code SELECT ... FOR UPDATE}, the same lock T022's event edit takes). The lock is held until commit, so the
 *       event's status cannot change between the draft check and the commit: a concurrent publish/cancel (T027, a
 *       conditional update of that row) waits for this transaction, or this transaction waits for it and then sees the
 *       new status. Category mutations of one event are also serialised by it.</li>
 *   <li>For update/delete, load the category <b>within that event</b>
 *       ({@link TicketCategoryRepository#findByIdAndEventId}).</li>
 *   <li>Apply the domain rules: draft only ({@code 409 INVALID_STATE_TRANSITION}), value rules.</li>
 *   <li>Flush inside the method, so a duplicate name is detected here: only a violation of
 *       {@value TicketCategoryRepository#NAME_UNIQUE_CONSTRAINT} becomes {@code 409 DUPLICATE_TICKET_CATEGORY_NAME};
 *       any other integrity failure is rethrown unchanged. The unique key is the authority (no pre-check).</li>
 * </ol>
 *
 * <p><b>Not found:</b> creating on a missing or foreign event → {@code 404} "Event not found." (as T022). Updating or
 * deleting → one identical {@code 404} "Ticket category not found." whether the event is missing, belongs to another
 * organiser, or the category is missing or belongs to another event, so nothing about other organisers' resources is
 * revealed. Existence is checked before the draft rule, so a {@code 409} only ever concerns the caller's own resource.
 */
@Service
public class OrganiserTicketCategoryService {

    static final String CATEGORY_NOT_FOUND_DETAIL = "Ticket category not found.";
    static final String DUPLICATE_NAME_DETAIL = "This event already has a ticket category with this name.";

    private static final Logger log = LoggerFactory.getLogger(OrganiserTicketCategoryService.class);

    private final EventRepository eventRepository;
    private final TicketCategoryRepository categoryRepository;
    private final Clock clock;

    public OrganiserTicketCategoryService(EventRepository eventRepository, TicketCategoryRepository categoryRepository,
            Clock clock) {
        this.eventRepository = eventRepository;
        this.categoryRepository = categoryRepository;
        this.clock = clock;
    }

    /** Adds a category to one of the organiser's own draft events. */
    @Transactional
    public TicketCategoryDetails create(long organiserId, long eventId, TicketCategoryDraft draft) {
        Event event = eventRepository.findByIdAndOrganiserIdForUpdate(eventId, organiserId)
                .orElseThrow(() -> new NotFoundException(OrganiserEventService.EVENT_NOT_FOUND_DETAIL));
        TicketCategory category = new TicketCategory(event, draft.name(), draft.price(), draft.sellableQuantity(),
                draft.perUserLimit(), Instant.now(clock));
        try {
            categoryRepository.saveAndFlush(category);
        } catch (DataIntegrityViolationException ex) {
            throw duplicateNameOr(ex);
        }
        log.info("Ticket category id={} created for event id={} by organiser id={}", category.getId(), eventId,
                organiserId);
        return TicketCategoryDetails.from(category);
    }

    /** Replaces the values of a category of one of the organiser's own draft events. */
    @Transactional
    public TicketCategoryDetails update(long organiserId, long eventId, long categoryId, TicketCategoryDraft draft) {
        TicketCategory category = lockEventAndFindCategory(organiserId, eventId, categoryId);
        category.update(draft.name(), draft.price(), draft.sellableQuantity(), draft.perUserLimit(),
                Instant.now(clock));
        try {
            categoryRepository.flush();
        } catch (DataIntegrityViolationException ex) {
            throw duplicateNameOr(ex);
        }
        log.info("Ticket category id={} of event id={} updated by organiser id={}", categoryId, eventId, organiserId);
        return TicketCategoryDetails.from(category);
    }

    /** Deletes a category of one of the organiser's own draft events. */
    @Transactional
    public void delete(long organiserId, long eventId, long categoryId) {
        TicketCategory category = lockEventAndFindCategory(organiserId, eventId, categoryId);
        category.getEvent().requireDraft();
        categoryRepository.delete(category);
        categoryRepository.flush();
        log.info("Ticket category id={} of event id={} deleted by organiser id={}", categoryId, eventId, organiserId);
    }

    private TicketCategory lockEventAndFindCategory(long organiserId, long eventId, long categoryId) {
        eventRepository.findByIdAndOrganiserIdForUpdate(eventId, organiserId)
                .orElseThrow(OrganiserTicketCategoryService::categoryNotFound);
        return categoryRepository.findByIdAndEventId(categoryId, eventId)
                .orElseThrow(OrganiserTicketCategoryService::categoryNotFound);
    }

    private static NotFoundException categoryNotFound() {
        return new NotFoundException(CATEGORY_NOT_FOUND_DETAIL);
    }

    private static RuntimeException duplicateNameOr(DataIntegrityViolationException ex) {
        if (UniqueConstraintViolations.isViolationOf(ex, TicketCategoryRepository.NAME_UNIQUE_CONSTRAINT)) {
            return new ConflictException(ErrorCode.DUPLICATE_TICKET_CATEGORY_NAME, DUPLICATE_NAME_DETAIL);
        }
        return ex;
    }
}
