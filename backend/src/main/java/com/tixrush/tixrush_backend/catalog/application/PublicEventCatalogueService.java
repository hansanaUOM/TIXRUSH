package com.tixrush.tixrush_backend.catalog.application;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tixrush.tixrush_backend.catalog.domain.Event;
import com.tixrush.tixrush_backend.catalog.domain.EventStatus;
import com.tixrush.tixrush_backend.catalog.domain.SaleStatus;
import com.tixrush.tixrush_backend.catalog.domain.TicketCategory;
import com.tixrush.tixrush_backend.catalog.infrastructure.EventRepository;
import com.tixrush.tixrush_backend.catalog.infrastructure.TicketCategoryRepository;
import com.tixrush.tixrush_backend.inventory.application.InventoryPoolDetails;
import com.tixrush.tixrush_backend.inventory.application.InventoryService;
import com.tixrush.tixrush_backend.inventory.domain.InventoryPoolStatus;
import com.tixrush.tixrush_backend.inventory.domain.InventorySourceType;
import com.tixrush.tixrush_backend.shared.error.NotFoundException;

/**
 * The public event catalogue (T029, FR-08): published events with their ticket categories, current availability and
 * derived {@link SaleStatus}. Read-only; no authentication (public GET route).
 *
 * <p><b>Visibility.</b> The list shows PUBLISHED events only. The detail also shows a CANCELLED event (saleStatus
 * CANCELLED, every category with {@code availableQuantity 0}); a DRAFT or missing event is the same {@code 404} "Event
 * not found.".
 *
 * <p><b>Queries</b> — a fixed number, whatever the page size or number of categories (no N+1):
 * <ol>
 *   <li>the page of events, filtered, ordered and paginated by MySQL ({@link EventRepository#findPublicPage}), plus
 *       its count query;</li>
 *   <li>all categories of those events in one query ({@link TicketCategoryRepository#findByEventIdInOrderByEventIdAscIdAsc});</li>
 *   <li>all their {@code TICKET_CATEGORY} pools in one query through the inventory module's public service
 *       ({@link InventoryService#findPools}).</li>
 * </ol>
 * The detail uses one query for each of the three. Everything is assembled in memory from that bounded data; mapping
 * touches no lazy association.
 *
 * <p><b>Availability</b> comes only from the pools: {@code available_quantity} of the category's ACTIVE pool. A CLOSED
 * pool (cancelled sale) counts as {@code 0}. A published category without a pool is a data inconsistency: it is
 * reported as {@code 0} (fail closed — nothing is offered that was never provisioned, and the sellable quantity is never
 * used as a stand-in) and logged as a warning; the list filter treats it the same way. {@code serverTime} is the
 * injected {@code Clock}'s time (UTC, microseconds) at which every status in the response was derived.
 */
@Service
public class PublicEventCatalogueService {

    private static final Logger log = LoggerFactory.getLogger(PublicEventCatalogueService.class);
    private static final EnumSet<EventStatus> PUBLIC_DETAIL_STATUSES =
            EnumSet.of(EventStatus.PUBLISHED, EventStatus.CANCELLED);

    private final EventRepository eventRepository;
    private final TicketCategoryRepository categoryRepository;
    private final InventoryService inventoryService;
    private final Clock clock;

    public PublicEventCatalogueService(EventRepository eventRepository, TicketCategoryRepository categoryRepository,
            InventoryService inventoryService, Clock clock) {
        this.eventRepository = eventRepository;
        this.categoryRepository = categoryRepository;
        this.inventoryService = inventoryService;
        this.clock = clock;
    }

    /**
     * One page of published events, oldest first.
     *
     * @param saleStatus derived status to filter by ({@code UPCOMING}, {@code ON_SALE}, {@code SOLD_OUT},
     *                   {@code ENDED}), or {@code null} for all published events
     * @param page       0-based page (validated by the caller)
     * @param size       page size (validated by the caller)
     */
    @Transactional(readOnly = true)
    public PublicEventView.PageResult list(SaleStatus saleStatus, int page, int size) {
        if (saleStatus == SaleStatus.CANCELLED) {
            throw new IllegalArgumentException("cancelled events are never listed");
        }
        Instant now = now();
        Page<Event> events = eventRepository.findPublicPage(
                saleStatus == null ? EventRepository.ANY_SALE_STATUS : saleStatus.name(), now,
                PageRequest.of(page, size));
        List<Long> eventIds = events.getContent().stream().map(Event::getId).toList();
        Map<Long, List<TicketCategory>> categories = categoriesByEvent(eventIds);
        Map<Long, InventoryPoolDetails> pools = pools(categories);
        return new PublicEventView.PageResult(
                events.map(event -> view(event, categories.getOrDefault(event.getId(), List.of()), pools, now)), now);
    }

    /** A published or cancelled event; {@code 404} for a draft or a missing event. */
    @Transactional(readOnly = true)
    public PublicEventView.Detail get(long eventId) {
        Instant now = now();
        Event event = eventRepository.findByIdAndStatusIn(eventId, PUBLIC_DETAIL_STATUSES)
                .orElseThrow(() -> new NotFoundException(OrganiserEventService.EVENT_NOT_FOUND_DETAIL));
        Map<Long, List<TicketCategory>> categories = categoriesByEvent(List.of(eventId));
        Map<Long, InventoryPoolDetails> pools = pools(categories);
        return new PublicEventView.Detail(view(event, categories.getOrDefault(eventId, List.of()), pools, now), now);
    }

    private Instant now() {
        return Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
    }

    private Map<Long, List<TicketCategory>> categoriesByEvent(List<Long> eventIds) {
        Map<Long, List<TicketCategory>> byEvent = new LinkedHashMap<>();
        if (eventIds.isEmpty()) {
            return byEvent;
        }
        for (TicketCategory category : categoryRepository.findByEventIdInOrderByEventIdAscIdAsc(eventIds)) {
            // getEvent() is a proxy or an already-loaded entity; getId() never triggers a query.
            byEvent.computeIfAbsent(category.getEvent().getId(), id -> new ArrayList<>()).add(category);
        }
        return byEvent;
    }

    private Map<Long, InventoryPoolDetails> pools(Map<Long, List<TicketCategory>> categories) {
        List<Long> categoryIds = categories.values().stream().flatMap(List::stream).map(TicketCategory::getId)
                .toList();
        return inventoryService.findPools(InventorySourceType.TICKET_CATEGORY, categoryIds);
    }

    private PublicEventView view(Event event, List<TicketCategory> categories, Map<Long, InventoryPoolDetails> pools,
            Instant now) {
        List<PublicEventView.Category> views = new ArrayList<>(categories.size());
        boolean anyStockAvailable = false;
        for (TicketCategory category : categories) {
            int available = availableQuantity(event, category, pools.get(category.getId()));
            anyStockAvailable |= available > 0;
            views.add(new PublicEventView.Category(category.getId(), category.getName(), category.getPrice(),
                    category.getPerUserLimit(), available));
        }
        SaleStatus saleStatus = SaleStatus.derive(event.getStatus() == EventStatus.CANCELLED, event.getSaleStartsAt(),
                event.getSaleEndsAt(), anyStockAvailable, now);
        return new PublicEventView(event.getId(), event.getTitle(), event.getDescription(), event.getVenue(),
                event.getEventStartsAt(), event.getSaleStartsAt(), event.getSaleEndsAt(), event.getStatus(),
                saleStatus, views);
    }

    private static int availableQuantity(Event event, TicketCategory category, InventoryPoolDetails pool) {
        if (pool == null) {
            log.warn("Public catalogue: no inventory pool for ticket category id={} of {} event id={}; "
                    + "reported as 0 available", category.getId(), event.getStatus(), event.getId());
            return 0;
        }
        return pool.status() == InventoryPoolStatus.ACTIVE ? pool.availableQuantity() : 0;
    }
}
