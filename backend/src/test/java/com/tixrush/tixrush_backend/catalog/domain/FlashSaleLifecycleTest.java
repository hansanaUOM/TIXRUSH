package com.tixrush.tixrush_backend.catalog.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.tixrush.tixrush_backend.shared.error.BusinessException;
import com.tixrush.tixrush_backend.shared.error.ConflictException;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;

/** T028: {@link FlashSale#publish} and {@link FlashSale#cancel} (no database). */
class FlashSaleLifecycleTest {

    private static final Instant CREATED = Instant.parse("2026-12-20T08:00:00Z");
    private static final Instant SALE_START = Instant.parse("2027-01-10T10:00:00Z");
    private static final Instant SALE_END = Instant.parse("2027-01-10T12:00:00Z");
    private static final Instant NOW = Instant.parse("2026-12-21T09:00:00.123456789Z");

    private static FlashSale draft() {
        return new FlashSale(7L, "Merch Drop", null, SALE_START, SALE_END, CREATED);
    }

    @Test
    void publishMovesADraftToPublishedAndStampsUpdatedAt() {
        FlashSale sale = draft();

        sale.publish(2, NOW);

        assertThat(sale.getStatus()).isEqualTo(FlashSaleStatus.PUBLISHED);
        assertThat(sale.getUpdatedAt()).isEqualTo(Instant.parse("2026-12-21T09:00:00.123456Z"));
        assertThat(sale.getCreatedAt()).isEqualTo(CREATED);
        assertThat(sale.getTitle()).isEqualTo("Merch Drop");
    }

    @Test
    void publishIsAllowedWhileTheSaleIsRunningButNotAfterItEnded() {
        FlashSale running = draft();
        running.publish(1, Instant.parse("2027-01-10T11:00:00Z"));
        assertThat(running.getStatus()).isEqualTo(FlashSaleStatus.PUBLISHED);

        FlashSale justBeforeEnd = draft();
        justBeforeEnd.publish(1, SALE_END.minusNanos(1000));
        assertThat(justBeforeEnd.getStatus()).isEqualTo(FlashSaleStatus.PUBLISHED);

        for (Instant tooLate : new Instant[] {SALE_END, SALE_END.plusNanos(1000), Instant.parse("2027-06-01T00:00:00Z")}) {
            FlashSale sale = draft();
            assertThatThrownBy(() -> sale.publish(1, tooLate))
                    .isInstanceOfSatisfying(BusinessException.class, ex -> {
                        assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_SALE_CONFIGURATION);
                        assertThat(ex).hasMessage(
                                "The sale has already ended (saleEndsAt must be in the future to publish).");
                    });
            assertThat(sale.getStatus()).isEqualTo(FlashSaleStatus.DRAFT);
            assertThat(sale.getUpdatedAt()).isEqualTo(CREATED);
        }
    }

    @Test
    void theEndedSaleMessageIsTheSameForEventsAndFlashSales() {
        assertThat(FlashSale.SALE_ALREADY_ENDED_DETAIL).isEqualTo(Event.SALE_ALREADY_ENDED_DETAIL);
    }

    @Test
    void publishNeedsAtLeastOneProduct() {
        FlashSale sale = draft();

        assertThatThrownBy(() -> sale.publish(0, NOW))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_SALE_CONFIGURATION);
                    assertThat(ex).hasMessage("Add at least one product before publishing the flash sale.");
                });
        assertThat(sale.getStatus()).isEqualTo(FlashSaleStatus.DRAFT);
    }

    @Test
    void publishRejectsAnInconsistentStoredSaleWindow() {
        FlashSale sale = draft();
        ReflectionTestUtils.setField(sale, "saleEndsAt", SALE_START); // as if corrupted in storage

        assertThatThrownBy(() -> sale.publish(1, NOW)).isInstanceOfSatisfying(BusinessException.class, ex -> {
            assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_SALE_CONFIGURATION);
            assertThat(ex).hasMessage(CatalogRules.SALE_WINDOW_DETAIL);
        });
        assertThat(sale.getStatus()).isEqualTo(FlashSaleStatus.DRAFT);
    }

    @Test
    void onlyADraftCanBePublishedAndTheStatusIsCheckedFirst() {
        FlashSale published = draft();
        published.publish(1, NOW);
        FlashSale cancelled = draft();
        cancelled.cancel(NOW);

        for (FlashSale sale : new FlashSale[] {published, cancelled}) {
            FlashSaleStatus before = sale.getStatus();
            assertThatThrownBy(() -> sale.publish(0, Instant.parse("2028-01-01T00:00:00Z")))
                    .isInstanceOfSatisfying(ConflictException.class, ex -> {
                        assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
                        assertThat(ex).hasMessage("Only draft flash sales can be published.");
                    });
            assertThat(sale.getStatus()).isEqualTo(before);
        }
    }

    @Test
    void cancelWorksFromDraftAndFromPublishedAndReportsThePreviousStatus() {
        FlashSale draft = draft();
        assertThat(draft.cancel(NOW)).isEqualTo(FlashSaleStatus.DRAFT);
        assertThat(draft.getStatus()).isEqualTo(FlashSaleStatus.CANCELLED);

        FlashSale published = draft();
        published.publish(1, NOW);
        Instant later = Instant.parse("2027-01-10T11:00:00Z");
        assertThat(published.cancel(later)).isEqualTo(FlashSaleStatus.PUBLISHED);
        assertThat(published.getStatus()).isEqualTo(FlashSaleStatus.CANCELLED);
        assertThat(published.getUpdatedAt()).isEqualTo(later);
    }

    @Test
    void cancelIsAllowedEvenAfterTheSaleEnded() {
        FlashSale published = draft();
        published.publish(1, NOW);

        published.cancel(Instant.parse("2027-03-01T00:00:00Z"));

        assertThat(published.getStatus()).isEqualTo(FlashSaleStatus.CANCELLED);
    }

    @Test
    void aCancelledFlashSaleCannotBeCancelledAgainOrEdited() {
        FlashSale sale = draft();
        sale.cancel(NOW);
        Instant updated = sale.getUpdatedAt();

        assertThatThrownBy(() -> sale.cancel(NOW.plusSeconds(5)))
                .isInstanceOfSatisfying(ConflictException.class, ex -> {
                    assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
                    assertThat(ex).hasMessage("This flash sale is already cancelled.");
                });
        assertThat(sale.getUpdatedAt()).isEqualTo(updated);
        assertThatThrownBy(sale::requireDraft).isInstanceOf(ConflictException.class);
    }

    @Test
    void transitionsRejectAMissingOrEarlierTimeAndANegativeCount() {
        FlashSale sale = draft();

        assertThatThrownBy(() -> sale.publish(1, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> sale.publish(1, CREATED.minusSeconds(1))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> sale.publish(-1, NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> sale.cancel(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> sale.cancel(CREATED.minusSeconds(1))).isInstanceOf(IllegalArgumentException.class);
        assertThat(sale.getStatus()).isEqualTo(FlashSaleStatus.DRAFT);
    }
}
