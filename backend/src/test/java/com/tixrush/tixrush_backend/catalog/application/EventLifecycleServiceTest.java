package com.tixrush.tixrush_backend.catalog.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;

import com.tixrush.tixrush_backend.catalog.domain.Event;
import com.tixrush.tixrush_backend.catalog.domain.EventStatus;
import com.tixrush.tixrush_backend.catalog.domain.TicketCategory;
import com.tixrush.tixrush_backend.catalog.infrastructure.EventRepository;
import com.tixrush.tixrush_backend.catalog.infrastructure.TicketCategoryRepository;
import com.tixrush.tixrush_backend.inventory.application.InventoryPoolAlreadyExistsException;
import com.tixrush.tixrush_backend.inventory.application.InventoryService;
import com.tixrush.tixrush_backend.inventory.application.NewInventoryPool;
import com.tixrush.tixrush_backend.inventory.domain.InventorySourceType;
import com.tixrush.tixrush_backend.shared.error.BusinessException;
import com.tixrush.tixrush_backend.shared.error.ConflictException;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;
import com.tixrush.tixrush_backend.shared.error.NotFoundException;

/**
 * T027: {@link EventLifecycleService} with mocks and a fixed clock: the owned event is locked before anything else,
 * categories are read under the lock, one pool per category is requested through {@link InventoryService}, and
 * nothing is caught. The real transaction, rollback and races run against MySQL in {@code EventLifecycleApiIT} and
 * {@code EventLifecycleConcurrencyIT}.
 */
class EventLifecycleServiceTest {

    private static final long ORGANISER = 7L;
    private static final long EVENT_ID = 5L;
    private static final Instant NOW = Instant.parse("2026-12-21T09:00:00Z");

    private final EventRepository eventRepository = mock(EventRepository.class);
    private final TicketCategoryRepository categoryRepository = mock(TicketCategoryRepository.class);
    private final InventoryService inventoryService = mock(InventoryService.class);
    private final EventLifecycleService service = new EventLifecycleService(eventRepository, categoryRepository,
            inventoryService, Clock.fixed(NOW, ZoneOffset.UTC));

    private final Event event = event();

    private static Event event() {
        Event event = new Event(ORGANISER, "Concert", null, "Colombo", Instant.parse("2027-02-01T18:30:00Z"),
                Instant.parse("2027-01-10T10:00:00Z"), Instant.parse("2027-01-20T10:00:00Z"),
                Instant.parse("2026-12-20T00:00:00Z"));
        ReflectionTestUtils.setField(event, "id", EVENT_ID);
        return event;
    }

    private TicketCategory category(long id, String name, int quantity) {
        TicketCategory category = new TicketCategory(event, name, new BigDecimal("2500.00"), quantity, 4,
                Instant.parse("2026-12-20T01:00:00Z"));
        ReflectionTestUtils.setField(category, "id", id);
        return category;
    }

    @Test
    void publishLocksTheEventReadsCategoriesThenCreatesOnePoolPerCategory() {
        List<TicketCategory> categories = List.of(category(11L, "General", 100), category(12L, "VIP", 20));
        given(eventRepository.findByIdAndOrganiserIdForUpdate(EVENT_ID, ORGANISER)).willReturn(Optional.of(event));
        given(categoryRepository.findByEventIdOrderByIdAsc(EVENT_ID)).willReturn(categories);

        EventDetails result = service.publish(ORGANISER, EVENT_ID);

        assertThat(result.status()).isEqualTo(EventStatus.PUBLISHED);
        assertThat(result.updatedAt()).isEqualTo(NOW);
        InOrder order = inOrder(eventRepository, categoryRepository, inventoryService);
        order.verify(eventRepository).findByIdAndOrganiserIdForUpdate(EVENT_ID, ORGANISER);
        order.verify(categoryRepository).findByEventIdOrderByIdAsc(EVENT_ID);
        order.verify(eventRepository).flush();
        order.verify(inventoryService).createPool(new NewInventoryPool(InventorySourceType.TICKET_CATEGORY, 11L, 100));
        order.verify(inventoryService).createPool(new NewInventoryPool(InventorySourceType.TICKET_CATEGORY, 12L, 20));
        order.verifyNoMoreInteractions();
    }

    @Test
    void missingOrForeignEventIs404AndNothingElseHappens() {
        given(eventRepository.findByIdAndOrganiserIdForUpdate(anyLong(), anyLong())).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.publish(ORGANISER, EVENT_ID))
                .isInstanceOf(NotFoundException.class).hasMessage("Event not found.");
        assertThatThrownBy(() -> service.cancel(ORGANISER, EVENT_ID))
                .isInstanceOf(NotFoundException.class).hasMessage("Event not found.");
        verifyNoInteractions(categoryRepository, inventoryService);
    }

    @Test
    void publishWithoutCategoriesIs400AndCreatesNoPools() {
        given(eventRepository.findByIdAndOrganiserIdForUpdate(EVENT_ID, ORGANISER)).willReturn(Optional.of(event));
        given(categoryRepository.findByEventIdOrderByIdAsc(EVENT_ID)).willReturn(List.of());

        assertThatThrownBy(() -> service.publish(ORGANISER, EVENT_ID)).isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_SALE_CONFIGURATION));
        verifyNoInteractions(inventoryService);
        assertThat(event.getStatus()).isEqualTo(EventStatus.DRAFT);
    }

    @Test
    void publishOfANonDraftIs409AndCreatesNoPools() {
        List<TicketCategory> categories = List.of(category(11L, "G", 1));
        event.cancel(NOW);
        given(eventRepository.findByIdAndOrganiserIdForUpdate(EVENT_ID, ORGANISER)).willReturn(Optional.of(event));
        given(categoryRepository.findByEventIdOrderByIdAsc(EVENT_ID)).willReturn(categories);

        assertThatThrownBy(() -> service.publish(ORGANISER, EVENT_ID)).isInstanceOfSatisfying(ConflictException.class,
                ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION));
        verifyNoInteractions(inventoryService);
    }

    @Test
    void aPoolCreationFailureIsPropagatedNotSwallowed() {
        given(eventRepository.findByIdAndOrganiserIdForUpdate(EVENT_ID, ORGANISER)).willReturn(Optional.of(event));
        given(categoryRepository.findByEventIdOrderByIdAsc(EVENT_ID))
                .willReturn(List.of(category(11L, "General", 100), category(12L, "VIP", 20)));
        InventoryPoolAlreadyExistsException failure = new InventoryPoolAlreadyExistsException();
        given(inventoryService.createPool(new NewInventoryPool(InventorySourceType.TICKET_CATEGORY, 12L, 20)))
                .willThrow(failure);

        assertThatThrownBy(() -> service.publish(ORGANISER, EVENT_ID)).isSameAs(failure);
    }

    @Test
    void cancellingAPublishedEventClosesThePoolsOfAllItsCategories() {
        List<TicketCategory> categories = List.of(category(11L, "General", 100), category(12L, "VIP", 20));
        event.publish(categories.size(), NOW);
        given(eventRepository.findByIdAndOrganiserIdForUpdate(EVENT_ID, ORGANISER)).willReturn(Optional.of(event));
        given(categoryRepository.findByEventIdOrderByIdAsc(EVENT_ID)).willReturn(categories);

        EventDetails result = service.cancel(ORGANISER, EVENT_ID);

        assertThat(result.status()).isEqualTo(EventStatus.CANCELLED);
        InOrder order = inOrder(eventRepository, categoryRepository, inventoryService);
        order.verify(eventRepository).findByIdAndOrganiserIdForUpdate(EVENT_ID, ORGANISER);
        order.verify(eventRepository).flush();
        order.verify(categoryRepository).findByEventIdOrderByIdAsc(EVENT_ID);
        order.verify(inventoryService).closePools(InventorySourceType.TICKET_CATEGORY, List.of(11L, 12L));
    }

    @Test
    void cancellingADraftTouchesNoPools() {
        given(eventRepository.findByIdAndOrganiserIdForUpdate(EVENT_ID, ORGANISER)).willReturn(Optional.of(event));

        assertThat(service.cancel(ORGANISER, EVENT_ID).status()).isEqualTo(EventStatus.CANCELLED);
        verifyNoInteractions(inventoryService);
        verify(categoryRepository, never()).findByEventIdOrderByIdAsc(anyLong());
    }

    @Test
    void cancellingACancelledEventIs409AndClosesNothing() {
        event.cancel(NOW);
        given(eventRepository.findByIdAndOrganiserIdForUpdate(EVENT_ID, ORGANISER)).willReturn(Optional.of(event));

        assertThatThrownBy(() -> service.cancel(ORGANISER, EVENT_ID)).isInstanceOfSatisfying(ConflictException.class,
                ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION));
        verify(inventoryService, never()).closePools(any(), anyCollection());
    }

    @Test
    void aPoolClosingFailureIsPropagatedNotSwallowed() {
        List<TicketCategory> categories = List.of(category(11L, "G", 1));
        event.publish(1, NOW);
        given(eventRepository.findByIdAndOrganiserIdForUpdate(EVENT_ID, ORGANISER)).willReturn(Optional.of(event));
        given(categoryRepository.findByEventIdOrderByIdAsc(EVENT_ID)).willReturn(categories);
        IllegalStateException failure = new IllegalStateException("pool missing");
        given(inventoryService.closePools(any(), anyCollection())).willThrow(failure);

        assertThatThrownBy(() -> service.cancel(ORGANISER, EVENT_ID)).isSameAs(failure);
    }
}
