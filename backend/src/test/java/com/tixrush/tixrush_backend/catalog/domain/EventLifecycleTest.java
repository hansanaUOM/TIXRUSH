package com.tixrush.tixrush_backend.catalog.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.tixrush.tixrush_backend.shared.error.BusinessException;
import com.tixrush.tixrush_backend.shared.error.ConflictException;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;

/** T027: {@link Event#publish} and {@link Event#cancel} (no database). */
class EventLifecycleTest {

    private static final Instant CREATED = Instant.parse("2026-12-20T08:00:00Z");
    private static final Instant SALE_START = Instant.parse("2027-01-10T10:00:00Z");
    private static final Instant SALE_END = Instant.parse("2027-01-20T10:00:00Z");
    private static final Instant EVENT_START = Instant.parse("2027-02-01T18:30:00Z");
    private static final Instant NOW = Instant.parse("2026-12-21T09:00:00.123456789Z");

    private static Event draft() {
        return new Event(7L, "Concert", null, "Colombo", EVENT_START, SALE_START, SALE_END, CREATED);
    }

    @Test
    void publishMovesADraftToPublishedAndStampsUpdatedAt() {
        Event event = draft();

        event.publish(2, NOW);

        assertThat(event.getStatus()).isEqualTo(EventStatus.PUBLISHED);
        assertThat(event.getUpdatedAt()).isEqualTo(Instant.parse("2026-12-21T09:00:00.123456Z"));
        assertThat(event.getCreatedAt()).isEqualTo(CREATED);
        assertThat(event.getTitle()).isEqualTo("Concert");
    }

    @Test
    void publishIsAllowedWhileTheSaleIsRunningButNotAfterItEnded() {
        Event running = draft();
        running.publish(1, Instant.parse("2027-01-15T00:00:00Z"));
        assertThat(running.getStatus()).isEqualTo(EventStatus.PUBLISHED);

        Event justBeforeEnd = draft();
        justBeforeEnd.publish(1, SALE_END.minusNanos(1000));
        assertThat(justBeforeEnd.getStatus()).isEqualTo(EventStatus.PUBLISHED);

        for (Instant tooLate : new Instant[] {SALE_END, SALE_END.plusNanos(1000), Instant.parse("2027-06-01T00:00:00Z")}) {
            Event event = draft();
            assertThatThrownBy(() -> event.publish(1, tooLate))
                    .isInstanceOfSatisfying(BusinessException.class, ex -> {
                        assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_SALE_CONFIGURATION);
                        assertThat(ex).hasMessage(Event.SALE_ALREADY_ENDED_DETAIL);
                    });
            assertThat(event.getStatus()).isEqualTo(EventStatus.DRAFT);
            assertThat(event.getUpdatedAt()).isEqualTo(CREATED);
        }
    }

    @Test
    void publishNeedsAtLeastOneTicketCategory() {
        Event event = draft();

        assertThatThrownBy(() -> event.publish(0, NOW))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_SALE_CONFIGURATION);
                    assertThat(ex).hasMessage("Add at least one ticket category before publishing the event.");
                });
        assertThat(event.getStatus()).isEqualTo(EventStatus.DRAFT);
    }

    @Test
    void publishRejectsAnInconsistentStoredSaleWindow() {
        Event event = draft();
        ReflectionTestUtils.setField(event, "saleEndsAt", SALE_START); // as if corrupted in storage

        assertThatThrownBy(() -> event.publish(1, NOW)).isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_SALE_CONFIGURATION));
        assertThat(event.getStatus()).isEqualTo(EventStatus.DRAFT);
    }

    @Test
    void onlyADraftCanBePublishedAndTheStatusIsCheckedFirst() {
        Event published = draft();
        published.publish(1, NOW);
        Event cancelled = draft();
        cancelled.cancel(NOW);

        for (Event event : new Event[] {published, cancelled}) {
            EventStatus before = event.getStatus();
            // Even with no categories and an ended sale, a non-draft is a 409, not a 400.
            assertThatThrownBy(() -> event.publish(0, Instant.parse("2028-01-01T00:00:00Z")))
                    .isInstanceOfSatisfying(ConflictException.class, ex -> {
                        assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
                        assertThat(ex).hasMessage("Only draft events can be published.");
                    });
            assertThat(event.getStatus()).isEqualTo(before);
        }
    }

    @Test
    void cancelWorksFromDraftAndFromPublishedAndReportsThePreviousStatus() {
        Event draft = draft();
        assertThat(draft.cancel(NOW)).isEqualTo(EventStatus.DRAFT);
        assertThat(draft.getStatus()).isEqualTo(EventStatus.CANCELLED);

        Event published = draft();
        published.publish(1, NOW);
        Instant later = Instant.parse("2027-01-15T00:00:00Z");
        assertThat(published.cancel(later)).isEqualTo(EventStatus.PUBLISHED);
        assertThat(published.getStatus()).isEqualTo(EventStatus.CANCELLED);
        assertThat(published.getUpdatedAt()).isEqualTo(later);
    }

    @Test
    void cancelIsAllowedEvenAfterTheSaleEnded() {
        Event published = draft();
        published.publish(1, NOW);

        published.cancel(Instant.parse("2027-03-01T00:00:00Z"));

        assertThat(published.getStatus()).isEqualTo(EventStatus.CANCELLED);
    }

    @Test
    void aCancelledEventCannotBeCancelledAgain() {
        Event event = draft();
        event.cancel(NOW);
        Instant updated = event.getUpdatedAt();

        assertThatThrownBy(() -> event.cancel(NOW.plusSeconds(5)))
                .isInstanceOfSatisfying(ConflictException.class, ex -> {
                    assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
                    assertThat(ex).hasMessage("This event is already cancelled.");
                });
        assertThat(event.getUpdatedAt()).isEqualTo(updated);
    }

    @Test
    void aCancelledEventCanNoLongerBeEdited() {
        Event event = draft();
        event.cancel(NOW);

        assertThatThrownBy(event::requireDraft).isInstanceOf(ConflictException.class);
    }

    @Test
    void transitionsRejectAMissingOrEarlierTimeAndANegativeCount() {
        Event event = draft();

        assertThatThrownBy(() -> event.publish(1, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> event.publish(1, CREATED.minusSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> event.publish(-1, NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> event.cancel(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> event.cancel(CREATED.minusSeconds(1))).isInstanceOf(IllegalArgumentException.class);
        assertThat(event.getStatus()).isEqualTo(EventStatus.DRAFT);
    }
}
