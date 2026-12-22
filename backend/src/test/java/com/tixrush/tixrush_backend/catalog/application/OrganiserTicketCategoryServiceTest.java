package com.tixrush.tixrush_backend.catalog.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.math.BigDecimal;
import java.sql.SQLIntegrityConstraintViolationException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

import com.tixrush.tixrush_backend.catalog.domain.Event;
import com.tixrush.tixrush_backend.catalog.domain.EventStatus;
import com.tixrush.tixrush_backend.catalog.domain.TicketCategory;
import com.tixrush.tixrush_backend.catalog.infrastructure.EventRepository;
import com.tixrush.tixrush_backend.catalog.infrastructure.TicketCategoryRepository;
import com.tixrush.tixrush_backend.shared.error.ConflictException;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;
import com.tixrush.tixrush_backend.shared.error.NotFoundException;

/**
 * T023: {@link OrganiserTicketCategoryService} with mocked repositories and a fixed clock: lock-first ordering,
 * owner/event scoping, the draft rule and duplicate-name mapping. Runs for real against MySQL in
 * {@code OrganiserTicketCategoryApiIT}.
 */
class OrganiserTicketCategoryServiceTest {

    private static final long ORGANISER = 7L;
    private static final long EVENT_ID = 5L;
    private static final Instant NOW = Instant.parse("2026-12-21T09:00:00Z");
    private static final TicketCategoryDraft DRAFT = new TicketCategoryDraft(" VIP ", new BigDecimal("7500.5"), 20, 2);

    private final EventRepository eventRepository = mock(EventRepository.class);
    private final TicketCategoryRepository categoryRepository = mock(TicketCategoryRepository.class);
    private final OrganiserTicketCategoryService service = new OrganiserTicketCategoryService(eventRepository,
            categoryRepository, Clock.fixed(NOW, ZoneOffset.UTC));

    private final Event event = event();

    private static Event event() {
        Event event = new Event(ORGANISER, "Concert", null, "Colombo", Instant.parse("2027-02-01T18:30:00Z"),
                Instant.parse("2027-01-10T10:00:00Z"), Instant.parse("2027-01-20T10:00:00Z"),
                Instant.parse("2026-12-20T00:00:00Z"));
        ReflectionTestUtils.setField(event, "id", EVENT_ID);
        return event;
    }

    private TicketCategory storedCategory(long id) {
        TicketCategory category = new TicketCategory(event, "General", new BigDecimal("2500.00"), 100, 4,
                Instant.parse("2026-12-20T00:00:00Z"));
        ReflectionTestUtils.setField(category, "id", id);
        return category;
    }

    private void ownedEvent() {
        given(eventRepository.findByIdAndOrganiserIdForUpdate(EVENT_ID, ORGANISER)).willReturn(Optional.of(event));
    }

    private void publish() {
        ReflectionTestUtils.setField(event, "status", EventStatus.PUBLISHED); // no transition method until T027
    }

    /** What Spring Data throws for a duplicate on a named unique key (structure observed against MySQL 8.4). */
    private static DataIntegrityViolationException duplicateOn(String constraint) {
        var sql = new SQLIntegrityConstraintViolationException(
                "Duplicate entry '5-VIP' for key 'ticket_categories." + constraint + "'", "23000", 1062);
        var hibernate = new ConstraintViolationException("could not execute statement", sql, "insert ...",
                ConstraintViolationException.ConstraintKind.UNIQUE, "ticket_categories." + constraint);
        return new DataIntegrityViolationException("could not execute statement", hibernate);
    }

    // --- create -------------------------------------------------------------------------------------------------------

    @Test
    void createLocksTheOwnedEventFirstThenSavesAndFlushes() {
        ownedEvent();
        given(categoryRepository.saveAndFlush(any(TicketCategory.class))).willAnswer(invocation -> {
            TicketCategory saved = invocation.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", 11L);
            return saved;
        });

        TicketCategoryDetails created = service.create(ORGANISER, EVENT_ID, DRAFT);

        assertThat(created).isEqualTo(new TicketCategoryDetails(11L, "VIP", new BigDecimal("7500.50"), 20, 2));
        InOrder order = inOrder(eventRepository, categoryRepository);
        order.verify(eventRepository).findByIdAndOrganiserIdForUpdate(EVENT_ID, ORGANISER);
        order.verify(categoryRepository).saveAndFlush(any(TicketCategory.class));
    }

    @Test
    void createOnAMissingOrForeignEventIsNotFound() {
        given(eventRepository.findByIdAndOrganiserIdForUpdate(EVENT_ID, ORGANISER)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.create(ORGANISER, EVENT_ID, DRAFT))
                .isInstanceOf(NotFoundException.class).hasMessage("Event not found.");
        verify(categoryRepository, never()).saveAndFlush(any());
    }

    @Test
    void createOnANonDraftEventIsAConflictAndSavesNothing() {
        ownedEvent();
        publish();

        assertThatThrownBy(() -> service.create(ORGANISER, EVENT_ID, DRAFT))
                .isInstanceOfSatisfying(ConflictException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION));
        verify(categoryRepository, never()).saveAndFlush(any());
    }

    @Test
    void duplicateNameOnCreateBecomes409() {
        ownedEvent();
        given(categoryRepository.saveAndFlush(any())).willThrow(duplicateOn("uk_ticket_categories_event_name"));

        assertThatThrownBy(() -> service.create(ORGANISER, EVENT_ID, DRAFT))
                .isInstanceOfSatisfying(ConflictException.class, ex -> {
                    assertThat(ex.errorCode()).isEqualTo(ErrorCode.DUPLICATE_TICKET_CATEGORY_NAME);
                    assertThat(ex.getMessage()).isEqualTo(OrganiserTicketCategoryService.DUPLICATE_NAME_DETAIL);
                });
    }

    @Test
    void otherIntegrityFailuresAreRethrownUnchanged() {
        ownedEvent();
        DataIntegrityViolationException other = duplicateOn("PRIMARY");
        given(categoryRepository.saveAndFlush(any())).willThrow(other);

        assertThatThrownBy(() -> service.create(ORGANISER, EVENT_ID, DRAFT)).isSameAs(other);
    }

    // --- update -------------------------------------------------------------------------------------------------------

    @Test
    void updateReplacesTheValuesOfACategoryOfTheLockedEvent() {
        ownedEvent();
        TicketCategory category = storedCategory(11L);
        given(categoryRepository.findByIdAndEventId(11L, EVENT_ID)).willReturn(Optional.of(category));

        TicketCategoryDetails updated = service.update(ORGANISER, EVENT_ID, 11L, DRAFT);

        assertThat(updated).isEqualTo(new TicketCategoryDetails(11L, "VIP", new BigDecimal("7500.50"), 20, 2));
        assertThat(category.getUpdatedAt()).isEqualTo(NOW);
        InOrder order = inOrder(eventRepository, categoryRepository);
        order.verify(eventRepository).findByIdAndOrganiserIdForUpdate(EVENT_ID, ORGANISER);
        order.verify(categoryRepository).findByIdAndEventId(11L, EVENT_ID);
        order.verify(categoryRepository).flush();
    }

    @Test
    void updateAndDeleteGiveOneIdentical404ForEveryMissingOrForeignResource() {
        // Event missing or another organiser's: the category is never even looked up.
        given(eventRepository.findByIdAndOrganiserIdForUpdate(EVENT_ID, ORGANISER)).willReturn(Optional.empty());
        assertThatThrownBy(() -> service.update(ORGANISER, EVENT_ID, 11L, DRAFT))
                .isInstanceOf(NotFoundException.class).hasMessage("Ticket category not found.");
        assertThatThrownBy(() -> service.delete(ORGANISER, EVENT_ID, 11L))
                .isInstanceOf(NotFoundException.class).hasMessage("Ticket category not found.");
        verify(categoryRepository, never()).findByIdAndEventId(anyLong(), anyLong());

        // Own event, but the category is missing or belongs to another event.
        ownedEvent();
        given(categoryRepository.findByIdAndEventId(12L, EVENT_ID)).willReturn(Optional.empty());
        assertThatThrownBy(() -> service.update(ORGANISER, EVENT_ID, 12L, DRAFT))
                .isInstanceOf(NotFoundException.class).hasMessage("Ticket category not found.");
        assertThatThrownBy(() -> service.delete(ORGANISER, EVENT_ID, 12L))
                .isInstanceOf(NotFoundException.class).hasMessage("Ticket category not found.");
    }

    @Test
    void updateOfACategoryOfANonDraftEventIsAConflictAndChangesNothing() {
        ownedEvent();
        TicketCategory category = storedCategory(11L);
        given(categoryRepository.findByIdAndEventId(11L, EVENT_ID)).willReturn(Optional.of(category));
        publish();

        assertThatThrownBy(() -> service.update(ORGANISER, EVENT_ID, 11L, DRAFT))
                .isInstanceOfSatisfying(ConflictException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION));
        assertThat(category.getName()).isEqualTo("General");
        verify(categoryRepository, never()).flush();
    }

    @Test
    void duplicateNameOnRenameBecomes409() {
        ownedEvent();
        given(categoryRepository.findByIdAndEventId(11L, EVENT_ID)).willReturn(Optional.of(storedCategory(11L)));
        willThrow(duplicateOn("uk_ticket_categories_event_name")).given(categoryRepository).flush();

        assertThatThrownBy(() -> service.update(ORGANISER, EVENT_ID, 11L, DRAFT))
                .isInstanceOfSatisfying(ConflictException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.DUPLICATE_TICKET_CATEGORY_NAME));
    }

    // --- delete -------------------------------------------------------------------------------------------------------

    @Test
    void deleteRemovesACategoryOfTheLockedDraftEvent() {
        ownedEvent();
        TicketCategory category = storedCategory(11L);
        given(categoryRepository.findByIdAndEventId(11L, EVENT_ID)).willReturn(Optional.of(category));

        service.delete(ORGANISER, EVENT_ID, 11L);

        InOrder order = inOrder(eventRepository, categoryRepository);
        order.verify(eventRepository).findByIdAndOrganiserIdForUpdate(EVENT_ID, ORGANISER);
        order.verify(categoryRepository).delete(category);
        order.verify(categoryRepository).flush();
    }

    @Test
    void deleteOnANonDraftEventIsAConflictAndDeletesNothing() {
        ownedEvent();
        given(categoryRepository.findByIdAndEventId(11L, EVENT_ID)).willReturn(Optional.of(storedCategory(11L)));
        publish();

        assertThatThrownBy(() -> service.delete(ORGANISER, EVENT_ID, 11L))
                .isInstanceOfSatisfying(ConflictException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION));
        verify(categoryRepository, never()).delete(any());
    }
}
