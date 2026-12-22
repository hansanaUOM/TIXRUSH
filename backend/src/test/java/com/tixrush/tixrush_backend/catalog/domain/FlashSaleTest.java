package com.tixrush.tixrush_backend.catalog.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

import com.tixrush.tixrush_backend.shared.error.BusinessException;
import com.tixrush.tixrush_backend.shared.error.ConflictException;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;

/** T024: {@link FlashSale} invariants, mirroring the CHECK constraints of {@code flash_sales}. */
class FlashSaleTest {

    private static final Instant NOW = Instant.parse("2026-12-21T08:00:00.123456789Z");
    private static final Instant SALE_START = Instant.parse("2027-01-10T10:00:00Z");
    private static final Instant SALE_END = Instant.parse("2027-01-10T12:00:00Z");

    private static FlashSale sale(Long organiserId, String title, String description, Instant start, Instant end) {
        return new FlashSale(organiserId, title, description, start, end, NOW);
    }

    @Test
    void newFlashSaleIsADraftWithAllValuesSet() {
        FlashSale sale = sale(7L, "Midnight Merch Drop", "Limited tour merchandise.", SALE_START, SALE_END);

        assertThat(sale.getId()).isNull();
        assertThat(sale.getOrganiserId()).isEqualTo(7L);
        assertThat(sale.getTitle()).isEqualTo("Midnight Merch Drop");
        assertThat(sale.getDescription()).isEqualTo("Limited tour merchandise.");
        assertThat(sale.getSaleStartsAt()).isEqualTo(SALE_START);
        assertThat(sale.getSaleEndsAt()).isEqualTo(SALE_END);
        assertThat(sale.getStatus()).isEqualTo(FlashSaleStatus.DRAFT);
        assertThat(sale.getCreatedAt()).isEqualTo(Instant.parse("2026-12-21T08:00:00.123456Z"));
        assertThat(sale.getUpdatedAt()).isEqualTo(sale.getCreatedAt());
        assertThatCode(sale::requireDraft).doesNotThrowAnyException();
    }

    @Test
    void descriptionIsOptionalAndMayBeAtTheMaximumLength() {
        assertThat(sale(1L, "T", null, SALE_START, SALE_END).getDescription()).isNull();
        String longest = "d".repeat(FlashSale.DESCRIPTION_MAX_LENGTH);
        assertThat(sale(1L, "T", longest, SALE_START, SALE_END).getDescription()).isEqualTo(longest);
    }

    @Test
    void timesAreTruncatedToMicroseconds() {
        FlashSale sale = sale(1L, "T", null, Instant.parse("2027-01-10T10:00:00.000000999Z"),
                Instant.parse("2027-01-10T10:00:00.000001999Z"));

        assertThat(sale.getSaleStartsAt()).isEqualTo(Instant.parse("2027-01-10T10:00:00Z"));
        assertThat(sale.getSaleEndsAt()).isEqualTo(Instant.parse("2027-01-10T10:00:00.000001Z"));
    }

    @Test
    void saleMustEndStrictlyAfterItStarts() {
        assertInvalidWindow(() -> sale(1L, "T", null, SALE_END, SALE_START));
        assertInvalidWindow(() -> sale(1L, "T", null, SALE_START, SALE_START));
        // Equal at the stored precision (they differ only in nanoseconds MySQL cannot keep): rejected too.
        assertInvalidWindow(() -> sale(1L, "T", null, Instant.parse("2027-01-10T10:00:00.000000100Z"),
                Instant.parse("2027-01-10T10:00:00.000000900Z")));
        // One microsecond later is valid.
        assertThatCode(() -> sale(1L, "T", null, SALE_START, SALE_START.plusNanos(1000)))
                .doesNotThrowAnyException();
    }

    @Test
    void saleWindowErrorIsTheSameAsForEvents() {
        assertThat(FlashSale.SALE_WINDOW_DETAIL).isEqualTo(Event.SALE_WINDOW_DETAIL);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "\t\n"})
    void rejectsABlankTitle(String title) {
        assertThatThrownBy(() -> sale(1L, title, null, SALE_START, SALE_END))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("title");
    }

    @Test
    void rejectsAMissingOrOverlongTitleButAcceptsTheMaximum() {
        assertThatThrownBy(() -> sale(1L, null, null, SALE_START, SALE_END))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("title");
        assertThatThrownBy(() -> sale(1L, "t".repeat(FlashSale.TITLE_MAX_LENGTH + 1), null, SALE_START, SALE_END))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("title");
        assertThat(sale(1L, "t".repeat(FlashSale.TITLE_MAX_LENGTH), null, SALE_START, SALE_END).getTitle())
                .hasSize(200);
    }

    @Test
    void rejectsABlankOrOverlongDescription() {
        assertThatThrownBy(() -> sale(1L, "T", "   ", SALE_START, SALE_END))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("description");
        assertThatThrownBy(() -> sale(1L, "T", "d".repeat(FlashSale.DESCRIPTION_MAX_LENGTH + 1), SALE_START,
                SALE_END)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("description");
    }

    @Test
    void rejectsMissingOrInvalidRequiredValues() {
        assertThatThrownBy(() -> sale(null, "T", null, SALE_START, SALE_END))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("organiserId");
        assertThatThrownBy(() -> sale(0L, "T", null, SALE_START, SALE_END))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("organiserId");
        assertThatThrownBy(() -> sale(1L, "T", null, null, SALE_END))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("saleStartsAt");
        assertThatThrownBy(() -> sale(1L, "T", null, SALE_START, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("saleEndsAt");
        assertThatThrownBy(() -> new FlashSale(1L, "T", null, SALE_START, SALE_END, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("now");
    }

    @ParameterizedTest
    @EnumSource(value = FlashSaleStatus.class, names = {"PUBLISHED", "CANCELLED"})
    void requireDraftRejectsANonDraftFlashSale(FlashSaleStatus status) {
        FlashSale sale = sale(1L, "T", null, SALE_START, SALE_END);
        ReflectionTestUtils.setField(sale, "status", status);

        assertThatThrownBy(sale::requireDraft)
                .isInstanceOfSatisfying(ConflictException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION))
                .hasMessage(FlashSale.NOT_DRAFT_DETAIL);
    }

    // --- updateDraft (T025) -------------------------------------------------------------------------------------------

    @Test
    void updateDraftReplacesAllEditableDetailsAndKeepsIdentity() {
        FlashSale sale = sale(7L, "Old", "Old description", SALE_START, SALE_END);
        Instant later = NOW.plusSeconds(60);

        sale.updateDraft("New", null, Instant.parse("2027-02-01T10:00:00.0000009Z"),
                Instant.parse("2027-02-02T10:00:00Z"), later);

        assertThat(sale.getTitle()).isEqualTo("New");
        assertThat(sale.getDescription()).isNull();
        assertThat(sale.getSaleStartsAt()).isEqualTo(Instant.parse("2027-02-01T10:00:00Z"));
        assertThat(sale.getSaleEndsAt()).isEqualTo(Instant.parse("2027-02-02T10:00:00Z"));
        assertThat(sale.getOrganiserId()).isEqualTo(7L);
        assertThat(sale.getStatus()).isEqualTo(FlashSaleStatus.DRAFT);
        assertThat(sale.getCreatedAt()).isEqualTo(Instant.parse("2026-12-21T08:00:00.123456Z"));
        assertThat(sale.getUpdatedAt()).isEqualTo(Instant.parse("2026-12-21T08:01:00.123456Z"));
    }

    @Test
    void rejectedUpdateDraftChangesNothing() {
        FlashSale sale = sale(7L, "Old", "Old description", SALE_START, SALE_END);

        assertInvalidWindow(() -> sale.updateDraft("New", null, SALE_END, SALE_START, NOW));
        assertThatThrownBy(() -> sale.updateDraft(" ", null, SALE_START, SALE_END, NOW))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("title");
        assertThatThrownBy(() -> sale.updateDraft("New", null, SALE_START, SALE_END, NOW.minusSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("createdAt");

        assertThat(sale.getTitle()).isEqualTo("Old");
        assertThat(sale.getDescription()).isEqualTo("Old description");
        assertThat(sale.getSaleEndsAt()).isEqualTo(SALE_END);
        assertThat(sale.getUpdatedAt()).isEqualTo(sale.getCreatedAt());
    }

    @ParameterizedTest
    @EnumSource(value = FlashSaleStatus.class, names = {"PUBLISHED", "CANCELLED"})
    void onlyADraftCanBeUpdated(FlashSaleStatus status) {
        FlashSale sale = sale(1L, "T", null, SALE_START, SALE_END);
        ReflectionTestUtils.setField(sale, "status", status);

        assertThatThrownBy(() -> sale.updateDraft("Changed", null, SALE_START, SALE_END, NOW))
                .isInstanceOfSatisfying(ConflictException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION));
        assertThat(sale.getTitle()).isEqualTo("T");
    }

    private static void assertInvalidWindow(ThrowingCallable creation) {
        assertThatThrownBy(creation)
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_SALE_CONFIGURATION))
                .hasMessage(CatalogRules.SALE_WINDOW_DETAIL);
    }
}
