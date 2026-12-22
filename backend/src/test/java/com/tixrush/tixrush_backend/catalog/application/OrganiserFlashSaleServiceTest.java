package com.tixrush.tixrush_backend.catalog.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;

import com.tixrush.tixrush_backend.catalog.domain.FlashSale;
import com.tixrush.tixrush_backend.catalog.domain.FlashSaleStatus;
import com.tixrush.tixrush_backend.catalog.domain.SaleProduct;
import com.tixrush.tixrush_backend.catalog.infrastructure.FlashSaleRepository;
import com.tixrush.tixrush_backend.catalog.infrastructure.SaleProductRepository;
import com.tixrush.tixrush_backend.shared.error.BusinessException;
import com.tixrush.tixrush_backend.shared.error.ConflictException;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;
import com.tixrush.tixrush_backend.shared.error.NotFoundException;

/**
 * T025: {@link OrganiserFlashSaleService} with mocked repositories and a fixed clock: owner-scoped lookups, lock-first
 * edits and deletion, the draft rule and the shared sale-window rule. Runs for real against MySQL in
 * {@code OrganiserFlashSaleApiIT} and {@code FlashSaleConcurrencyIT}.
 */
class OrganiserFlashSaleServiceTest {

    private static final long ORGANISER = 7L;
    private static final long SALE_ID = 5L;
    private static final Instant NOW = Instant.parse("2026-12-21T09:00:00Z");
    private static final Instant START = Instant.parse("2027-01-10T10:00:00Z");
    private static final Instant END = Instant.parse("2027-01-10T12:00:00Z");
    private static final FlashSaleDraft DRAFT = new FlashSaleDraft("Merch Drop", null, START, END);

    private final FlashSaleRepository flashSaleRepository = mock(FlashSaleRepository.class);
    private final SaleProductRepository productRepository = mock(SaleProductRepository.class);
    private final OrganiserFlashSaleService service = new OrganiserFlashSaleService(flashSaleRepository,
            productRepository, Clock.fixed(NOW, ZoneOffset.UTC));

    private final FlashSale stored = stored();

    private static FlashSale stored() {
        FlashSale sale = new FlashSale(ORGANISER, "Old", "Old description", START, END,
                Instant.parse("2026-12-20T00:00:00Z"));
        ReflectionTestUtils.setField(sale, "id", SALE_ID);
        return sale;
    }

    private void owned() {
        given(flashSaleRepository.findByIdAndOrganiserIdForUpdate(SALE_ID, ORGANISER)).willReturn(Optional.of(stored));
    }

    private void publish() {
        ReflectionTestUtils.setField(stored, "status", FlashSaleStatus.PUBLISHED); // no transition method until T028
    }

    @Test
    void createSavesADraftOwnedByTheCallerWithTheClockTime() {
        given(flashSaleRepository.save(any(FlashSale.class))).willAnswer(invocation -> {
            FlashSale saved = invocation.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", 11L);
            return saved;
        });

        FlashSaleDetails created = service.create(ORGANISER, DRAFT);

        assertThat(created).isEqualTo(new FlashSaleDetails(11L, "Merch Drop", null, START, END,
                FlashSaleStatus.DRAFT, NOW, NOW));
        verify(flashSaleRepository).save(org.mockito.ArgumentMatchers.argThat(
                sale -> sale.getOrganiserId() == ORGANISER));
    }

    @Test
    void createWithAnInvalidSaleWindowSavesNothing() {
        assertThatThrownBy(() -> service.create(ORGANISER, new FlashSaleDraft("X", null, END, START)))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_SALE_CONFIGURATION));
        verify(flashSaleRepository, never()).save(any());
    }

    @Test
    void listIsOwnerScopedAndPaginatedByTheRepository() {
        given(flashSaleRepository.findByOrganiserIdOrderByIdAsc(ORGANISER, PageRequest.of(2, 10)))
                .willReturn(new PageImpl<>(List.of(stored), PageRequest.of(2, 10), 21));

        var page = service.list(ORGANISER, 2, 10);

        assertThat(page.getContent()).extracting(FlashSaleDetails::id).containsExactly(SALE_ID);
        assertThat(page.getTotalElements()).isEqualTo(21);
    }

    @Test
    void getReturnsTheFlashSaleWithItsProductsFromOneQuery() {
        given(flashSaleRepository.findByIdAndOrganiserId(SALE_ID, ORGANISER)).willReturn(Optional.of(stored));
        SaleProduct first = new SaleProduct(stored, "Hoodie", null, new BigDecimal("999.99"), 50, 2, NOW);
        SaleProduct second = new SaleProduct(stored, "Hoodie", "Size L", new BigDecimal("999.99"), 30, 2, NOW);
        ReflectionTestUtils.setField(first, "id", 1L);
        ReflectionTestUtils.setField(second, "id", 2L);
        given(productRepository.findByFlashSaleIdOrderByIdAsc(SALE_ID)).willReturn(List.of(first, second));

        FlashSaleWithProducts detail = service.get(ORGANISER, SALE_ID);

        assertThat(detail.flashSale().id()).isEqualTo(SALE_ID);
        assertThat(detail.products()).extracting(SaleProductDetails::id).containsExactly(1L, 2L);
        verify(productRepository).findByFlashSaleIdOrderByIdAsc(SALE_ID);
    }

    @Test
    void getOfAMissingOrForeignFlashSaleIsNotFoundAndLoadsNoProducts() {
        given(flashSaleRepository.findByIdAndOrganiserId(SALE_ID, ORGANISER)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(ORGANISER, SALE_ID))
                .isInstanceOf(NotFoundException.class).hasMessage("Flash sale not found.");
        verify(productRepository, never()).findByFlashSaleIdOrderByIdAsc(anyLong());
    }

    @Test
    void updateLocksTheOwnedFlashSaleFirstAndAppliesTheDraft() {
        owned();

        FlashSaleDetails updated = service.update(ORGANISER, SALE_ID,
                new FlashSaleDraft("New", "New description", START, END.plusSeconds(60)));

        assertThat(updated.title()).isEqualTo("New");
        assertThat(updated.description()).isEqualTo("New description");
        assertThat(updated.saleEndsAt()).isEqualTo(END.plusSeconds(60));
        assertThat(updated.updatedAt()).isEqualTo(NOW);
        InOrder order = inOrder(flashSaleRepository);
        order.verify(flashSaleRepository).findByIdAndOrganiserIdForUpdate(SALE_ID, ORGANISER);
        order.verify(flashSaleRepository).flush();
    }

    @Test
    void updateOfAMissingOrForeignFlashSaleIsNotFound() {
        given(flashSaleRepository.findByIdAndOrganiserIdForUpdate(SALE_ID, ORGANISER)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.update(ORGANISER, SALE_ID, DRAFT))
                .isInstanceOf(NotFoundException.class).hasMessage("Flash sale not found.");
        verify(flashSaleRepository, never()).flush();
    }

    @Test
    void updateOfANonDraftIsAConflictAndChangesNothing() {
        owned();
        publish();

        assertThatThrownBy(() -> service.update(ORGANISER, SALE_ID, DRAFT))
                .isInstanceOfSatisfying(ConflictException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION));
        assertThat(stored.getTitle()).isEqualTo("Old");
    }

    @Test
    void deleteLocksThenRemovesProductsBeforeTheFlashSale() {
        owned();

        service.delete(ORGANISER, SALE_ID);

        InOrder order = inOrder(flashSaleRepository, productRepository);
        order.verify(flashSaleRepository).findByIdAndOrganiserIdForUpdate(SALE_ID, ORGANISER);
        order.verify(productRepository).deleteByFlashSaleId(SALE_ID);
        order.verify(flashSaleRepository).delete(stored);
        order.verify(flashSaleRepository).flush();
    }

    @Test
    void deleteOfAMissingOrForeignFlashSaleIsNotFoundAndDeletesNothing() {
        given(flashSaleRepository.findByIdAndOrganiserIdForUpdate(SALE_ID, ORGANISER)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.delete(ORGANISER, SALE_ID)).isInstanceOf(NotFoundException.class);
        verify(productRepository, never()).deleteByFlashSaleId(anyLong());
        verify(flashSaleRepository, never()).delete(any());
    }

    @Test
    void deleteOfANonDraftIsAConflictAndDeletesNothing() {
        owned();
        publish();

        assertThatThrownBy(() -> service.delete(ORGANISER, SALE_ID))
                .isInstanceOfSatisfying(ConflictException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION));
        verify(productRepository, never()).deleteByFlashSaleId(anyLong());
        verify(flashSaleRepository, never()).delete(any());
    }
}
