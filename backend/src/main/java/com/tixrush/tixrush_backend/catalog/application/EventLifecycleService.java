package com.tixrush.tixrush_backend.catalog.application;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tixrush.tixrush_backend.catalog.domain.Event;
import com.tixrush.tixrush_backend.catalog.domain.EventStatus;
import com.tixrush.tixrush_backend.catalog.domain.TicketCategory;
import com.tixrush.tixrush_backend.catalog.infrastructure.EventRepository;
import com.tixrush.tixrush_backend.catalog.infrastructure.TicketCategoryRepository;
import com.tixrush.tixrush_backend.inventory.application.InventoryService;
import com.tixrush.tixrush_backend.inventory.application.NewInventoryPool;
import com.tixrush.tixrush_backend.inventory.domain.InventorySourceType;
import com.tixrush.tixrush_backend.shared.error.NotFoundException;

/**
 * Event lifecycle (T027, FR-05/09, plan §4.4): publish (DRAFT → PUBLISHED, one inventory pool per ticket category)
 * and cancel (DRAFT/PUBLISHED → CANCELLED, the pools closed). Callers are authorised as {@code ORGANISER} by the URL
 * rule; {@code organiserId} is always the authenticated user.
 *
 * <p><b>One transaction per operation, atomic.</b> Each method is a single {@code @Transactional} unit:
 * <ol>
 *   <li>Lock the owned event row with {@link EventRepository#findByIdAndOrganiserIdForUpdate} (owner-scoped
 *       {@code SELECT ... FOR UPDATE}; missing and foreign events are the same {@code 404} "Event not found."). This is
 *       the same lock that T022's event edit and every T023 ticket-category mutation take first, so publish, cancel,
 *       edits and category changes of one event are fully serialised: each sees the others' committed result, and no
 *       category can be added, changed or removed between the moment publish reads the categories and its commit.</li>
 *   <li>Read the categories under that lock (one query).</li>
 *   <li>Apply the transition in {@link Event} ({@code 409 INVALID_STATE_TRANSITION} / {@code 400
 *       INVALID_SALE_CONFIGURATION}).</li>
 *   <li>Create or close the pools through the inventory module's public {@link InventoryService} (decision D-03;
 *       catalog never touches inventory's repository or entity). Its methods are {@code REQUIRED}: they join this
 *       transaction, so the status change and every pool change commit together or not at all. Their exceptions are
 *       never caught here: any failure (e.g. {@code InventoryPoolAlreadyExistsException}, 409, or an inconsistent
 *       pool, 500) rolls back the status change and every pool already created or closed in this attempt.</li>
 * </ol>
 *
 * <p>Concurrency: two publishes of one event — the second waits for the lock, then sees PUBLISHED → {@code 409};
 * publish vs cancel — whichever locks first wins, the other then sees its committed result (cancel after publish
 * closes the new pools; publish after cancel is {@code 409}). The unique key on inventory pools is a further backstop
 * against duplicate pools. The status change is a managed-entity update protected by the row lock, which serves the
 * same purpose as a conditional {@code WHERE status = 'DRAFT'} update.
 *
 * <p>Q-07: a published event may be cancelled whatever has been sold; reservations and orders are not touched and
 * nothing is refunded (out of scope).
 */
@Service
public class EventLifecycleService {

    private static final Logger log = LoggerFactory.getLogger(EventLifecycleService.class);

    private final EventRepository eventRepository;
    private final TicketCategoryRepository categoryRepository;
    private final InventoryService inventoryService;
    private final Clock clock;

    public EventLifecycleService(EventRepository eventRepository, TicketCategoryRepository categoryRepository,
            InventoryService inventoryService, Clock clock) {
        this.eventRepository = eventRepository;
        this.categoryRepository = categoryRepository;
        this.inventoryService = inventoryService;
        this.clock = clock;
    }

    /**
     * Publishes one of the organiser's own DRAFT events and provisions one ACTIVE pool per ticket category
     * ({@code total = available = sellable quantity}).
     */
    @Transactional
    public EventDetails publish(long organiserId, long eventId) {
        Event event = lockOwnedEvent(organiserId, eventId);
        List<TicketCategory> categories = categoryRepository.findByEventIdOrderByIdAsc(eventId);
        event.publish(categories.size(), Instant.now(clock));
        eventRepository.flush();
        for (TicketCategory category : categories) {
            inventoryService.createPool(new NewInventoryPool(InventorySourceType.TICKET_CATEGORY, category.getId(),
                    category.getSellableQuantity()));
        }
        log.info("Event id={} published by organiser id={} with {} inventory pools", eventId, organiserId,
                categories.size());
        return EventDetails.from(event);
    }

    /**
     * Cancels one of the organiser's own DRAFT or PUBLISHED events; if it was published, closes the pools of all its
     * ticket categories (counters unchanged). A draft has no pools, so none are touched.
     */
    @Transactional
    public EventDetails cancel(long organiserId, long eventId) {
        Event event = lockOwnedEvent(organiserId, eventId);
        EventStatus previous = event.cancel(Instant.now(clock));
        eventRepository.flush();
        int closed = 0;
        if (previous == EventStatus.PUBLISHED) {
            List<Long> categoryIds = categoryRepository.findByEventIdOrderByIdAsc(eventId).stream()
                    .map(TicketCategory::getId).toList();
            closed = inventoryService.closePools(InventorySourceType.TICKET_CATEGORY, categoryIds);
        }
        log.info("Event id={} cancelled by organiser id={} (was {}; {} inventory pools closed)", eventId, organiserId,
                previous, closed);
        return EventDetails.from(event);
    }

    private Event lockOwnedEvent(long organiserId, long eventId) {
        return eventRepository.findByIdAndOrganiserIdForUpdate(eventId, organiserId)
                .orElseThrow(() -> new NotFoundException(OrganiserEventService.EVENT_NOT_FOUND_DETAIL));
    }
}
