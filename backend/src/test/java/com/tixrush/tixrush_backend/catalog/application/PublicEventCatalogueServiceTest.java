package com.tixrush.tixrush_backend.catalog.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;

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
 * T029: {@link PublicEventCatalogueService} with mocks and a fixed clock: filter mapping, one batch query for
 * categories and one for pools, availability only from ACTIVE pools (closed or missing → 0), derived status and
 * serverTime. Runs against MySQL in {@code PublicEventCatalogueIT}.
 */
class PublicEventCatalogueServiceTest {

    private static final Instant NOW = Instant.parse("2030-02-01T00:00:00.123456789Z");
    private static final Instant NOW_MICROS = Instant.parse("2030-02-01T00:00:00.123456Z");

    private final EventRepository eventRepository = mock(EventRepository.class);
    private final TicketCategoryRepository categoryRepository = mock(TicketCategoryRepository.class);
    private final InventoryService inventoryService = mock(InventoryService.class);
    private final PublicEventCatalogueService service = new PublicEventCatalogueService(eventRepository,
            categoryRepository, inventoryService, Clock.fixed(NOW, ZoneOffset.UTC));

    private static Event event(long id, String saleStart, String saleEnd) {
        Event event = new Event(7L, "Event " + id, null, "Colombo", Instant.parse("2030-06-01T00:00:00Z"),
                Instant.parse(saleStart), Instant.parse(saleEnd), Instant.parse("2029-12-01T00:00:00Z"));
        ReflectionTestUtils.setField(event, "id", id);
        return event;
    }

    private static TicketCategory category(Event event, long id, String name) {
        TicketCategory category = new TicketCategory(event, name, new BigDecimal("2500.00"), 100, 4,
                Instant.parse("2029-12-01T01:00:00Z"));
        ReflectionTestUtils.setField(category, "id", id);
        return category;
    }

    private static InventoryPoolDetails pool(long categoryId, int available, InventoryPoolStatus status) {
        return new InventoryPoolDetails(categoryId * 10, InventorySourceType.TICKET_CATEGORY, categoryId, 100,
                available, 0, 100 - available, status, NOW, NOW);
    }

    private static void publish(Event event) {
        ReflectionTestUtils.setField(event, "status", EventStatus.PUBLISHED);
    }

    @Test
    void listLoadsOnePageThenAllCategoriesAndAllPoolsInOneQueryEach() {
        Event onSale = event(1L, "2030-01-15T00:00:00Z", "2030-02-15T00:00:00Z");
        Event soldOut = event(2L, "2030-01-15T00:00:00Z", "2030-02-15T00:00:00Z");
        List<TicketCategory> categories = List.of(category(onSale, 11L, "General"), category(onSale, 12L, "VIP"),
                category(soldOut, 21L, "General"));
        publish(onSale);
        publish(soldOut);
        given(eventRepository.findPublicPage(anyString(), any(), any()))
                .willReturn(new PageImpl<>(List.of(onSale, soldOut), PageRequest.of(0, 20), 2));
        given(categoryRepository.findByEventIdInOrderByEventIdAscIdAsc(List.of(1L, 2L))).willReturn(categories);
        given(inventoryService.findPools(InventorySourceType.TICKET_CATEGORY, List.of(11L, 12L, 21L))).willReturn(Map.of(
                11L, pool(11L, 0, InventoryPoolStatus.ACTIVE), 12L, pool(12L, 5, InventoryPoolStatus.ACTIVE),
                21L, pool(21L, 0, InventoryPoolStatus.ACTIVE)));

        PublicEventView.PageResult result = service.list(null, 0, 20);

        verify(eventRepository).findPublicPage("ANY", NOW_MICROS, PageRequest.of(0, 20));
        assertThat(result.serverTime()).isEqualTo(NOW_MICROS);
        assertThat(result.events().getTotalElements()).isEqualTo(2);
        PublicEventView first = result.events().getContent().get(0);
        assertThat(first.saleStatus()).as("one category sold out, the other not").isEqualTo(SaleStatus.ON_SALE);
        assertThat(first.status()).isEqualTo(EventStatus.PUBLISHED);
        assertThat(first.ticketCategories()).extracting(PublicEventView.Category::availableQuantity)
                .containsExactly(0, 5);
        assertThat(first.ticketCategories().get(0).price()).isEqualByComparingTo("2500.00");
        assertThat(result.events().getContent().get(1).saleStatus()).isEqualTo(SaleStatus.SOLD_OUT);
    }

    @Test
    void theStatusFilterIsPassedToTheDatabaseQueryByName() {
        given(eventRepository.findPublicPage(anyString(), any(), any()))
                .willReturn(new PageImpl<>(List.of(), PageRequest.of(1, 5), 0));

        for (SaleStatus filter : EnumSet.of(SaleStatus.UPCOMING, SaleStatus.ON_SALE, SaleStatus.SOLD_OUT,
                SaleStatus.ENDED)) {
            service.list(filter, 1, 5);
            verify(eventRepository).findPublicPage(filter.name(), NOW_MICROS, PageRequest.of(1, 5));
        }
        // An empty page needs neither categories nor pools.
        verify(categoryRepository, never()).findByEventIdInOrderByEventIdAscIdAsc(anyCollection());
    }

    @Test
    void cancelledIsNotAListFilter() {
        assertThatThrownBy(() -> service.list(SaleStatus.CANCELLED, 0, 20))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(eventRepository);
    }

    @Test
    void detailShowsPublishedAndCancelledEventsOnly() {
        given(eventRepository.findByIdAndStatusIn(eq(5L), any())).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(5L)).isInstanceOf(NotFoundException.class).hasMessage("Event not found.");
        verify(eventRepository).findByIdAndStatusIn(5L, EnumSet.of(EventStatus.PUBLISHED, EventStatus.CANCELLED));
        verifyNoInteractions(categoryRepository, inventoryService);
    }

    @Test
    void aCancelledEventIsCancelledWithNothingAvailableFromItsClosedPools() {
        Event event = event(3L, "2030-01-15T00:00:00Z", "2030-02-15T00:00:00Z");
        TicketCategory general = category(event, 31L, "General");
        ReflectionTestUtils.setField(event, "status", EventStatus.CANCELLED);
        given(eventRepository.findByIdAndStatusIn(eq(3L), any())).willReturn(Optional.of(event));
        given(categoryRepository.findByEventIdInOrderByEventIdAscIdAsc(List.of(3L))).willReturn(List.of(general));
        given(inventoryService.findPools(InventorySourceType.TICKET_CATEGORY, List.of(31L)))
                .willReturn(Map.of(31L, pool(31L, 80, InventoryPoolStatus.CLOSED)));

        PublicEventView.Detail detail = service.get(3L);

        assertThat(detail.event().status()).isEqualTo(EventStatus.CANCELLED);
        assertThat(detail.event().saleStatus()).isEqualTo(SaleStatus.CANCELLED);
        assertThat(detail.event().ticketCategories()).extracting(PublicEventView.Category::availableQuantity)
                .containsExactly(0);
        assertThat(detail.serverTime()).isEqualTo(NOW_MICROS);
    }

    @Test
    void aMissingPoolIsReportedAsNothingAvailableNeverAsTheSellableQuantity() {
        Event event = event(4L, "2030-01-15T00:00:00Z", "2030-02-15T00:00:00Z");
        TicketCategory general = category(event, 41L, "General");
        publish(event);
        given(eventRepository.findByIdAndStatusIn(eq(4L), any())).willReturn(Optional.of(event));
        given(categoryRepository.findByEventIdInOrderByEventIdAscIdAsc(List.of(4L))).willReturn(List.of(general));
        given(inventoryService.findPools(any(), anyCollection())).willReturn(Map.of());

        PublicEventView view = service.get(4L).event();

        assertThat(view.ticketCategories()).extracting(PublicEventView.Category::availableQuantity).containsExactly(0);
        assertThat(view.saleStatus()).isEqualTo(SaleStatus.SOLD_OUT);
    }

    @Test
    void anEventWithoutCategoriesHasNoStock() {
        Event event = event(6L, "2030-01-15T00:00:00Z", "2030-02-15T00:00:00Z");
        publish(event);
        given(eventRepository.findByIdAndStatusIn(anyLong(), any())).willReturn(Optional.of(event));
        given(categoryRepository.findByEventIdInOrderByEventIdAscIdAsc(List.of(6L))).willReturn(List.of());
        given(inventoryService.findPools(any(), anyCollection())).willReturn(Map.of());

        assertThat(service.get(6L).event().ticketCategories()).isEmpty();
    }
}
