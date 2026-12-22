package com.tixrush.tixrush_backend.catalog.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;

import com.tixrush.tixrush_backend.catalog.domain.Event;
import com.tixrush.tixrush_backend.catalog.domain.EventStatus;
import com.tixrush.tixrush_backend.catalog.infrastructure.EventRepository;
import com.tixrush.tixrush_backend.catalog.infrastructure.TicketCategoryRepository;
import com.tixrush.tixrush_backend.catalog.domain.TicketCategory;
import java.math.BigDecimal;
import com.tixrush.tixrush_backend.shared.error.BusinessException;
import com.tixrush.tixrush_backend.shared.error.ConflictException;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;
import com.tixrush.tixrush_backend.shared.error.NotFoundException;

/** T022: {@link OrganiserEventService} with a mocked repository and a fixed clock (ownership and rules; no DB). */
class OrganiserEventServiceTest {

    private static final long ORGANISER = 7L;
    private static final Instant NOW = Instant.parse("2026-12-21T09:00:00.123456789Z");
    private static final Instant SALE_START = Instant.parse("2027-01-10T10:00:00Z");
    private static final Instant SALE_END = Instant.parse("2027-01-20T10:00:00Z");
    private static final Instant EVENT_START = Instant.parse("2027-02-01T18:30:00Z");
    private static final EventDraft DRAFT = new EventDraft("Concert", "Desc", "Colombo", EVENT_START, SALE_START,
            SALE_END);

    private final EventRepository repository = mock(EventRepository.class);
    private final TicketCategoryRepository categoryRepository = mock(TicketCategoryRepository.class);
    private final OrganiserEventService service = new OrganiserEventService(repository, categoryRepository,
            Clock.fixed(NOW, ZoneOffset.UTC));

    private static Event stored(long id, Instant created) {
        Event event = new Event(ORGANISER, "Old", null, "Old venue", EVENT_START, SALE_START, SALE_END, created);
        ReflectionTestUtils.setField(event, "id", id);
        return event;
    }

    @Test
    void createSavesADraftOwnedByTheCallerStampedWithTheClock() {
        given(repository.save(any(Event.class))).willAnswer(invocation -> {
            Event event = invocation.getArgument(0);
            ReflectionTestUtils.setField(event, "id", 42L);
            return event;
        });

        EventDetails created = service.create(ORGANISER, DRAFT);

        ArgumentCaptor<Event> saved = ArgumentCaptor.forClass(Event.class);
        verify(repository).save(saved.capture());
        assertThat(saved.getValue().getOrganiserId()).isEqualTo(ORGANISER);
        assertThat(created).isEqualTo(new EventDetails(42L, "Concert", "Desc", "Colombo", EVENT_START, SALE_START,
                SALE_END, EventStatus.DRAFT, Instant.parse("2026-12-21T09:00:00.123456Z"),
                Instant.parse("2026-12-21T09:00:00.123456Z")));
    }

    @Test
    void createWithAnInvalidScheduleSavesNothing() {
        EventDraft invalid = new EventDraft("T", null, "V", EVENT_START, SALE_END, SALE_START);

        assertThatThrownBy(() -> service.create(ORGANISER, invalid))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_SALE_CONFIGURATION));
        verify(repository, never()).save(any());
    }

    @Test
    void listQueriesTheCallersEventsWithTheRequestedPage() {
        given(repository.findByOrganiserIdOrderByIdAsc(ORGANISER, PageRequest.of(2, 5)))
                .willReturn(new PageImpl<>(List.of(stored(1L, NOW)), PageRequest.of(2, 5), 11));

        var page = service.list(ORGANISER, 2, 5);

        assertThat(page.getContent()).extracting(EventDetails::id).containsExactly(1L);
        assertThat(page.getTotalElements()).isEqualTo(11);
    }

    @Test
    void getUsesTheOwnerScopedQueryAndHidesOtherOrganisersEvents() {
        given(repository.findByIdAndOrganiserId(5L, ORGANISER)).willReturn(Optional.of(stored(5L, NOW)));
        given(repository.findByIdAndOrganiserId(6L, ORGANISER)).willReturn(Optional.empty());

        assertThat(service.get(ORGANISER, 5L).event().title()).isEqualTo("Old");
        assertThatThrownBy(() -> service.get(ORGANISER, 6L))
                .isInstanceOf(NotFoundException.class).hasMessage(OrganiserEventService.EVENT_NOT_FOUND_DETAIL);
        verify(categoryRepository, never()).findByEventIdOrderByIdAsc(6L);
    }

    @Test
    void getIncludesTheEventsCategoriesInRepositoryOrderOrAnEmptyList() {
        Event event = stored(5L, NOW);
        TicketCategory general = new TicketCategory(event, "General", new BigDecimal("2500"), 100, 4, NOW);
        ReflectionTestUtils.setField(general, "id", 11L);
        TicketCategory vip = new TicketCategory(event, "VIP", new BigDecimal("7500.5"), 20, 2, NOW);
        ReflectionTestUtils.setField(vip, "id", 12L);
        given(repository.findByIdAndOrganiserId(5L, ORGANISER)).willReturn(Optional.of(event));
        given(categoryRepository.findByEventIdOrderByIdAsc(5L)).willReturn(List.of(general, vip));

        assertThat(service.get(ORGANISER, 5L).ticketCategories()).containsExactly(
                new TicketCategoryDetails(11L, "General", new BigDecimal("2500.00"), 100, 4),
                new TicketCategoryDetails(12L, "VIP", new BigDecimal("7500.50"), 20, 2));

        given(categoryRepository.findByEventIdOrderByIdAsc(5L)).willReturn(List.of());
        assertThat(service.get(ORGANISER, 5L).ticketCategories()).isNotNull().isEmpty();
    }

    @Test
    void updateLocksTheOwnedEventAndReplacesItsDetails() {
        Instant created = Instant.parse("2026-12-20T00:00:00Z");
        Event event = stored(5L, created);
        given(repository.findByIdAndOrganiserIdForUpdate(5L, ORGANISER)).willReturn(Optional.of(event));

        EventDetails updated = service.update(ORGANISER, 5L, DRAFT);

        assertThat(updated.title()).isEqualTo("Concert");
        assertThat(updated.description()).isEqualTo("Desc");
        assertThat(updated.createdAt()).isEqualTo(created);
        assertThat(updated.updatedAt()).isEqualTo(Instant.parse("2026-12-21T09:00:00.123456Z"));
        assertThat(event.getOrganiserId()).isEqualTo(ORGANISER);
        verify(repository).flush();
    }

    @Test
    void updateOfAMissingOrForeignEventIsNotFound() {
        given(repository.findByIdAndOrganiserIdForUpdate(6L, ORGANISER)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.update(ORGANISER, 6L, DRAFT))
                .isInstanceOf(NotFoundException.class).hasMessage(OrganiserEventService.EVENT_NOT_FOUND_DETAIL);
    }

    @Test
    void updateOfANonDraftEventIsAConflict() {
        Event event = stored(5L, NOW);
        ReflectionTestUtils.setField(event, "status", EventStatus.PUBLISHED);
        given(repository.findByIdAndOrganiserIdForUpdate(5L, ORGANISER)).willReturn(Optional.of(event));

        assertThatThrownBy(() -> service.update(ORGANISER, 5L, DRAFT))
                .isInstanceOfSatisfying(ConflictException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION));
        assertThat(event.getTitle()).isEqualTo("Old");
    }
}
