package com.tixrush.tixrush_backend.catalog.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.test.util.ReflectionTestUtils;

import com.tixrush.tixrush_backend.shared.error.BusinessException;
import com.tixrush.tixrush_backend.shared.error.ConflictException;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;

/**
 * T021/T022: {@link Event} invariants (mirroring the CHECK constraints of {@code events}), the schedule rules and
 * draft-only editing (no database).
 */
class EventTest {

    private static final Instant NOW = Instant.parse("2026-12-21T08:00:00Z");
    private static final Instant SALE_START = Instant.parse("2027-01-10T10:00:00Z");
    private static final Instant SALE_END = Instant.parse("2027-01-20T10:00:00Z");
    private static final Instant EVENT_START = Instant.parse("2027-02-01T18:30:00Z");

    private static Event event(Long organiserId, String title, String description, String venue, Instant saleStart,
            Instant saleEnd) {
        return new Event(organiserId, title, description, venue, EVENT_START, saleStart, saleEnd, NOW);
    }

    @Test
    void newEventIsADraftWithAllValuesSet() {
        Event event = new Event(7L, "Concert", "An evening", "Colombo", EVENT_START, SALE_START, SALE_END, NOW);

        assertThat(event.getId()).isNull();
        assertThat(event.getOrganiserId()).isEqualTo(7L);
        assertThat(event.getTitle()).isEqualTo("Concert");
        assertThat(event.getDescription()).isEqualTo("An evening");
        assertThat(event.getVenue()).isEqualTo("Colombo");
        assertThat(event.getEventStartsAt()).isEqualTo(EVENT_START);
        assertThat(event.getSaleStartsAt()).isEqualTo(SALE_START);
        assertThat(event.getSaleEndsAt()).isEqualTo(SALE_END);
        assertThat(event.getStatus()).isEqualTo(EventStatus.DRAFT);
        assertThat(event.getCreatedAt()).isEqualTo(NOW);
        assertThat(event.getUpdatedAt()).isEqualTo(NOW);
    }

    @Test
    void descriptionIsOptional() {
        assertThat(event(1L, "T", null, "V", SALE_START, SALE_END).getDescription()).isNull();
    }

    @Test
    void timesAreTruncatedToMicroseconds() {
        Event event = new Event(1L, "T", null, "V", Instant.parse("2027-02-01T00:00:00.123456789Z"),
                Instant.parse("2027-01-01T00:00:00.000000999Z"), SALE_END,
                Instant.parse("2026-12-21T00:00:00.999999999Z"));

        assertThat(event.getEventStartsAt()).isEqualTo(Instant.parse("2027-02-01T00:00:00.123456Z"));
        assertThat(event.getSaleStartsAt()).isEqualTo(Instant.parse("2027-01-01T00:00:00Z"));
        assertThat(event.getCreatedAt()).isEqualTo(Instant.parse("2026-12-21T00:00:00.999999Z"));
    }

    @Test
    void saleMustEndStrictlyAfterItStarts() {
        assertInvalidSchedule(() -> event(1L, "T", null, "V", SALE_END, SALE_START), Event.SALE_WINDOW_DETAIL);
        assertInvalidSchedule(() -> event(1L, "T", null, "V", SALE_START, SALE_START), Event.SALE_WINDOW_DETAIL);
        // Equal at the stored (microsecond) precision: MySQL would see end = start.
        assertInvalidSchedule(() -> event(1L, "T", null, "V", SALE_START, SALE_START.plusNanos(999)),
                Event.SALE_WINDOW_DETAIL);

        assertThat(event(1L, "T", null, "V", SALE_START, SALE_START.plusNanos(1000)).getSaleEndsAt())
                .isEqualTo(SALE_START.plusNanos(1000));
    }

    @Test
    void eventMustStartStrictlyAfterTheSaleStarts() {
        assertInvalidSchedule(() -> new Event(1L, "T", null, "V", SALE_START, SALE_START, SALE_END, NOW),
                Event.EVENT_START_DETAIL);
        assertInvalidSchedule(() -> new Event(1L, "T", null, "V", SALE_START.minusSeconds(1), SALE_START, SALE_END,
                NOW), Event.EVENT_START_DETAIL);
        assertInvalidSchedule(() -> new Event(1L, "T", null, "V", SALE_START.plusNanos(999), SALE_START, SALE_END,
                NOW), Event.EVENT_START_DETAIL);

        // Allowed: during the sale window (e.g. late sales for a running event) or after it.
        assertThat(new Event(1L, "T", null, "V", SALE_START.plusNanos(1000), SALE_START, SALE_END, NOW)
                .getEventStartsAt()).isEqualTo(SALE_START.plusNanos(1000));
        assertThat(new Event(1L, "T", null, "V", SALE_END.plusSeconds(1), SALE_START, SALE_END, NOW)).isNotNull();
    }

    // --- updateDraft --------------------------------------------------------------------------------------------------

    @Test
    void updateDraftReplacesEveryEditableDetailAndKeepsOrganiserStatusAndCreation() {
        Event event = new Event(7L, "Old", "Old description", "Old venue", EVENT_START, SALE_START, SALE_END, NOW);
        Instant later = NOW.plusSeconds(60).plusNanos(123_456_789);

        event.updateDraft("New", null, "New venue", EVENT_START.plusSeconds(3600), SALE_START.plusSeconds(1),
                SALE_END.plusSeconds(2), later);

        assertThat(event.getTitle()).isEqualTo("New");
        assertThat(event.getDescription()).isNull();
        assertThat(event.getVenue()).isEqualTo("New venue");
        assertThat(event.getEventStartsAt()).isEqualTo(EVENT_START.plusSeconds(3600));
        assertThat(event.getSaleStartsAt()).isEqualTo(SALE_START.plusSeconds(1));
        assertThat(event.getSaleEndsAt()).isEqualTo(SALE_END.plusSeconds(2));
        assertThat(event.getUpdatedAt()).isEqualTo(NOW.plusSeconds(60).plusNanos(123_456_000));
        assertThat(event.getOrganiserId()).isEqualTo(7L);
        assertThat(event.getStatus()).isEqualTo(EventStatus.DRAFT);
        assertThat(event.getCreatedAt()).isEqualTo(NOW);
    }

    @Test
    void rejectedUpdateLeavesTheEventUnchanged() {
        Event event = new Event(7L, "Old", null, "Old venue", EVENT_START, SALE_START, SALE_END, NOW);

        assertInvalidSchedule(() -> event.updateDraft("New", null, "New venue", EVENT_START, SALE_END, SALE_START,
                NOW.plusSeconds(1)), Event.SALE_WINDOW_DETAIL);
        assertThatThrownBy(() -> event.updateDraft(" ", null, "New venue", EVENT_START, SALE_START, SALE_END,
                NOW.plusSeconds(1))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> event.updateDraft("New", null, "New venue", EVENT_START, SALE_START, SALE_END,
                NOW.minusNanos(1000))).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("createdAt");

        assertThat(event.getTitle()).isEqualTo("Old");
        assertThat(event.getSaleStartsAt()).isEqualTo(SALE_START);
        assertThat(event.getUpdatedAt()).isEqualTo(NOW);
    }

    @ParameterizedTest
    @EnumSource(value = EventStatus.class, names = {"PUBLISHED", "CANCELLED"})
    void onlyADraftCanBeEdited(EventStatus status) {
        Event event = new Event(7L, "Old", null, "Old venue", EVENT_START, SALE_START, SALE_END, NOW);
        // No transition method exists yet (T027); simulate an event loaded from the database in this status.
        ReflectionTestUtils.setField(event, "status", status);

        assertThatThrownBy(() -> event.updateDraft("New", null, "V", EVENT_START, SALE_START, SALE_END,
                NOW.plusSeconds(1)))
                .isInstanceOfSatisfying(ConflictException.class, ex -> {
                    assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
                    assertThat(ex.getMessage()).isEqualTo(Event.NOT_DRAFT_DETAIL);
                });
        assertThat(event.getTitle()).isEqualTo("Old");
        assertThat(event.getStatus()).isEqualTo(status);
    }

    private static void assertInvalidSchedule(ThrowingCallable call, String detail) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BusinessException.class, ex -> {
            assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_SALE_CONFIGURATION);
            assertThat(ex.status().value()).isEqualTo(400);
            assertThat(ex.getMessage()).isEqualTo(detail);
        });
    }

    @Test
    void rejectsMissingOrInvalidValues() {
        assertThatThrownBy(() -> event(null, "T", null, "V", SALE_START, SALE_END))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("organiserId");
        assertThatThrownBy(() -> event(0L, "T", null, "V", SALE_START, SALE_END))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("organiserId");
        assertThatThrownBy(() -> event(1L, " \t", null, "V", SALE_START, SALE_END))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("title");
        assertThatThrownBy(() -> event(1L, "T", "  ", "V", SALE_START, SALE_END))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("description");
        assertThatThrownBy(() -> event(1L, "T", null, null, SALE_START, SALE_END))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("venue");
        assertThatThrownBy(() -> event(1L, "T", null, "V", null, SALE_END))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("saleStartsAt");
        assertThatThrownBy(() -> event(1L, "T", null, "V", SALE_START, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("saleEndsAt");
        assertThatThrownBy(() -> new Event(1L, "T", null, "V", null, SALE_START, SALE_END, NOW))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("eventStartsAt");
        assertThatThrownBy(() -> new Event(1L, "T", null, "V", EVENT_START, SALE_START, SALE_END, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("now");
    }

    @Test
    void textLengthsMatchTheColumns() {
        String title = "t".repeat(Event.TITLE_MAX_LENGTH);
        String description = "d".repeat(Event.DESCRIPTION_MAX_LENGTH);
        String venue = "v".repeat(Event.VENUE_MAX_LENGTH);
        assertThat(event(1L, title, description, venue, SALE_START, SALE_END).getTitle()).isEqualTo(title);

        assertThatThrownBy(() -> event(1L, title + "t", null, "V", SALE_START, SALE_END))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("title");
        assertThatThrownBy(() -> event(1L, "T", description + "d", "V", SALE_START, SALE_END))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("description");
        assertThatThrownBy(() -> event(1L, "T", null, venue + "v", SALE_START, SALE_END))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("venue");
    }
}
