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
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;

import com.tixrush.tixrush_backend.catalog.domain.FlashSale;
import com.tixrush.tixrush_backend.catalog.domain.FlashSaleStatus;
import com.tixrush.tixrush_backend.catalog.domain.SaleProduct;
import com.tixrush.tixrush_backend.catalog.infrastructure.FlashSaleRepository;
import com.tixrush.tixrush_backend.catalog.infrastructure.SaleProductRepository;
import com.tixrush.tixrush_backend.shared.error.ConflictException;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;
import com.tixrush.tixrush_backend.shared.error.NotFoundException;

/**
 * T025: {@link OrganiserSaleProductService} with mocked repositories and a fixed clock: every mutation locks the owned
 * parent flash sale first, product lookups are scoped to that flash sale, and the draft rule is checked on the locked
 * parent. Runs for real against MySQL in {@code OrganiserSaleProductApiIT} and {@code FlashSaleConcurrencyIT}.
 */
class OrganiserSaleProductServiceTest {

    private static final long ORGANISER = 7L;
    private static final long SALE_ID = 5L;
    private static final long PRODUCT_ID = 11L;
    private static final Instant NOW = Instant.parse("2026-12-21T09:00:00Z");
    private static final SaleProductDraft DRAFT = new SaleProductDraft(" Hoodie ", "Black", new BigDecimal("999.9"),
            50, 2);

    private final FlashSaleRepository flashSaleRepository = mock(FlashSaleRepository.class);
    private final SaleProductRepository productRepository = mock(SaleProductRepository.class);
    private final OrganiserSaleProductService service = new OrganiserSaleProductService(flashSaleRepository,
            productRepository, Clock.fixed(NOW, ZoneOffset.UTC));

    private final FlashSale flashSale = flashSale();

    private static FlashSale flashSale() {
        FlashSale sale = new FlashSale(ORGANISER, "Merch Drop", null, Instant.parse("2027-01-10T10:00:00Z"),
                Instant.parse("2027-01-10T12:00:00Z"), Instant.parse("2026-12-20T00:00:00Z"));
        ReflectionTestUtils.setField(sale, "id", SALE_ID);
        return sale;
    }

    private SaleProduct storedProduct() {
        SaleProduct product = new SaleProduct(flashSale, "Cap", null, new BigDecimal("500.00"), 10, 1,
                Instant.parse("2026-12-20T00:00:00Z"));
        ReflectionTestUtils.setField(product, "id", PRODUCT_ID);
        return product;
    }

    private void ownedFlashSale() {
        given(flashSaleRepository.findByIdAndOrganiserIdForUpdate(SALE_ID, ORGANISER))
                .willReturn(Optional.of(flashSale));
    }

    private void publish() {
        ReflectionTestUtils.setField(flashSale, "status", FlashSaleStatus.PUBLISHED); // no transition until T028
    }

    @Test
    void createLocksTheOwnedFlashSaleFirstThenSavesAndFlushes() {
        ownedFlashSale();
        given(productRepository.saveAndFlush(any(SaleProduct.class))).willAnswer(invocation -> {
            SaleProduct saved = invocation.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", PRODUCT_ID);
            return saved;
        });

        SaleProductDetails created = service.create(ORGANISER, SALE_ID, DRAFT);

        assertThat(created).isEqualTo(new SaleProductDetails(PRODUCT_ID, "Hoodie", "Black", new BigDecimal("999.90"),
                50, 2));
        InOrder order = inOrder(flashSaleRepository, productRepository);
        order.verify(flashSaleRepository).findByIdAndOrganiserIdForUpdate(SALE_ID, ORGANISER);
        order.verify(productRepository).saveAndFlush(any(SaleProduct.class));
    }

    @Test
    void createOnAMissingOrForeignFlashSaleIsNotFound() {
        given(flashSaleRepository.findByIdAndOrganiserIdForUpdate(SALE_ID, ORGANISER)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.create(ORGANISER, SALE_ID, DRAFT))
                .isInstanceOf(NotFoundException.class).hasMessage("Flash sale not found.");
        verify(productRepository, never()).saveAndFlush(any());
    }

    @Test
    void createOnANonDraftFlashSaleIsAConflictAndSavesNothing() {
        ownedFlashSale();
        publish();

        assertThatThrownBy(() -> service.create(ORGANISER, SALE_ID, DRAFT))
                .isInstanceOfSatisfying(ConflictException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION));
        verify(productRepository, never()).saveAndFlush(any());
    }

    @Test
    void updateLocksTheFlashSaleThenFindsTheProductWithinItAndFlushes() {
        ownedFlashSale();
        SaleProduct product = storedProduct();
        given(productRepository.findByIdAndFlashSaleId(PRODUCT_ID, SALE_ID)).willReturn(Optional.of(product));

        SaleProductDetails updated = service.update(ORGANISER, SALE_ID, PRODUCT_ID, DRAFT);

        assertThat(updated).isEqualTo(new SaleProductDetails(PRODUCT_ID, "Hoodie", "Black", new BigDecimal("999.90"),
                50, 2));
        assertThat(product.getUpdatedAt()).isEqualTo(NOW);
        InOrder order = inOrder(flashSaleRepository, productRepository);
        order.verify(flashSaleRepository).findByIdAndOrganiserIdForUpdate(SALE_ID, ORGANISER);
        order.verify(productRepository).findByIdAndFlashSaleId(PRODUCT_ID, SALE_ID);
        order.verify(productRepository).flush();
    }

    @Test
    void updateAndDeleteGiveTheSameNotFoundForAForeignFlashSaleOrAProductOutsideIt() {
        given(flashSaleRepository.findByIdAndOrganiserIdForUpdate(SALE_ID, ORGANISER)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.update(ORGANISER, SALE_ID, PRODUCT_ID, DRAFT))
                .isInstanceOf(NotFoundException.class).hasMessage("Sale product not found.");
        assertThatThrownBy(() -> service.delete(ORGANISER, SALE_ID, PRODUCT_ID))
                .isInstanceOf(NotFoundException.class).hasMessage("Sale product not found.");
        verify(productRepository, never()).findByIdAndFlashSaleId(anyLong(), anyLong());

        ownedFlashSale();
        given(productRepository.findByIdAndFlashSaleId(PRODUCT_ID, SALE_ID)).willReturn(Optional.empty());
        assertThatThrownBy(() -> service.update(ORGANISER, SALE_ID, PRODUCT_ID, DRAFT))
                .isInstanceOf(NotFoundException.class).hasMessage("Sale product not found.");
        assertThatThrownBy(() -> service.delete(ORGANISER, SALE_ID, PRODUCT_ID))
                .isInstanceOf(NotFoundException.class).hasMessage("Sale product not found.");
        verify(productRepository, never()).delete(any());
    }

    @Test
    void updateOnANonDraftFlashSaleIsAConflictAndChangesNothing() {
        ownedFlashSale();
        SaleProduct product = storedProduct();
        given(productRepository.findByIdAndFlashSaleId(PRODUCT_ID, SALE_ID)).willReturn(Optional.of(product));
        publish();

        assertThatThrownBy(() -> service.update(ORGANISER, SALE_ID, PRODUCT_ID, DRAFT))
                .isInstanceOfSatisfying(ConflictException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION));
        assertThat(product.getName()).isEqualTo("Cap");
        verify(productRepository, never()).flush();
    }

    @Test
    void deleteLocksFindsAndDeletesTheProduct() {
        ownedFlashSale();
        SaleProduct product = storedProduct();
        given(productRepository.findByIdAndFlashSaleId(PRODUCT_ID, SALE_ID)).willReturn(Optional.of(product));

        service.delete(ORGANISER, SALE_ID, PRODUCT_ID);

        InOrder order = inOrder(flashSaleRepository, productRepository);
        order.verify(flashSaleRepository).findByIdAndOrganiserIdForUpdate(SALE_ID, ORGANISER);
        order.verify(productRepository).findByIdAndFlashSaleId(PRODUCT_ID, SALE_ID);
        order.verify(productRepository).delete(product);
        order.verify(productRepository).flush();
    }

    @Test
    void deleteOnANonDraftFlashSaleIsAConflictAndDeletesNothing() {
        ownedFlashSale();
        given(productRepository.findByIdAndFlashSaleId(PRODUCT_ID, SALE_ID)).willReturn(Optional.of(storedProduct()));
        publish();

        assertThatThrownBy(() -> service.delete(ORGANISER, SALE_ID, PRODUCT_ID))
                .isInstanceOfSatisfying(ConflictException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION));
        verify(productRepository, never()).delete(any());
    }
}
