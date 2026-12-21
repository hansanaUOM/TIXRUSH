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

import com.tixrush.tixrush_backend.catalog.domain.FlashSale;
import com.tixrush.tixrush_backend.catalog.domain.FlashSaleStatus;
import com.tixrush.tixrush_backend.catalog.domain.SaleProduct;
import com.tixrush.tixrush_backend.catalog.infrastructure.FlashSaleRepository;
import com.tixrush.tixrush_backend.catalog.infrastructure.SaleProductRepository;
import com.tixrush.tixrush_backend.inventory.application.InventoryPoolAlreadyExistsException;
import com.tixrush.tixrush_backend.inventory.application.InventoryService;
import com.tixrush.tixrush_backend.inventory.application.NewInventoryPool;
import com.tixrush.tixrush_backend.inventory.domain.InventorySourceType;
import com.tixrush.tixrush_backend.shared.error.BusinessException;
import com.tixrush.tixrush_backend.shared.error.ConflictException;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;
import com.tixrush.tixrush_backend.shared.error.NotFoundException;

/**
 * T028: {@link FlashSaleLifecycleService} with mocks and a fixed clock: the owned flash sale is locked first, products
 * are read under the lock, one {@code SALE_PRODUCT} pool per product is requested, and nothing is caught. Real
 * transactions, rollback and races: {@code FlashSaleLifecycleApiIT}, {@code FlashSaleLifecycleConcurrencyIT}.
 */
class FlashSaleLifecycleServiceTest {

    private static final long ORGANISER = 7L;
    private static final long SALE_ID = 5L;
    private static final Instant NOW = Instant.parse("2026-12-21T09:00:00Z");

    private final FlashSaleRepository flashSaleRepository = mock(FlashSaleRepository.class);
    private final SaleProductRepository productRepository = mock(SaleProductRepository.class);
    private final InventoryService inventoryService = mock(InventoryService.class);
    private final FlashSaleLifecycleService service = new FlashSaleLifecycleService(flashSaleRepository,
            productRepository, inventoryService, Clock.fixed(NOW, ZoneOffset.UTC));

    private final FlashSale flashSale = flashSale();

    private static FlashSale flashSale() {
        FlashSale sale = new FlashSale(ORGANISER, "Merch Drop", null, Instant.parse("2027-01-10T10:00:00Z"),
                Instant.parse("2027-01-10T12:00:00Z"), Instant.parse("2026-12-20T00:00:00Z"));
        ReflectionTestUtils.setField(sale, "id", SALE_ID);
        return sale;
    }

    private SaleProduct product(long id, String name, int quantity) {
        SaleProduct product = new SaleProduct(flashSale, name, null, new BigDecimal("999.99"), quantity, 2,
                Instant.parse("2026-12-20T01:00:00Z"));
        ReflectionTestUtils.setField(product, "id", id);
        return product;
    }

    private void owned() {
        given(flashSaleRepository.findByIdAndOrganiserIdForUpdate(SALE_ID, ORGANISER))
                .willReturn(Optional.of(flashSale));
    }

    @Test
    void publishLocksTheFlashSaleReadsProductsThenCreatesOneSaleProductPoolPerProduct() {
        List<SaleProduct> products = List.of(product(11L, "Hoodie", 50), product(12L, "Cap", 200));
        owned();
        given(productRepository.findByFlashSaleIdOrderByIdAsc(SALE_ID)).willReturn(products);

        FlashSaleDetails result = service.publish(ORGANISER, SALE_ID);

        assertThat(result.status()).isEqualTo(FlashSaleStatus.PUBLISHED);
        assertThat(result.updatedAt()).isEqualTo(NOW);
        InOrder order = inOrder(flashSaleRepository, productRepository, inventoryService);
        order.verify(flashSaleRepository).findByIdAndOrganiserIdForUpdate(SALE_ID, ORGANISER);
        order.verify(productRepository).findByFlashSaleIdOrderByIdAsc(SALE_ID);
        order.verify(flashSaleRepository).flush();
        order.verify(inventoryService).createPool(new NewInventoryPool(InventorySourceType.SALE_PRODUCT, 11L, 50));
        order.verify(inventoryService).createPool(new NewInventoryPool(InventorySourceType.SALE_PRODUCT, 12L, 200));
        order.verifyNoMoreInteractions();
    }

    @Test
    void missingOrForeignFlashSaleIs404AndNothingElseHappens() {
        given(flashSaleRepository.findByIdAndOrganiserIdForUpdate(anyLong(), anyLong())).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.publish(ORGANISER, SALE_ID))
                .isInstanceOf(NotFoundException.class).hasMessage("Flash sale not found.");
        assertThatThrownBy(() -> service.cancel(ORGANISER, SALE_ID))
                .isInstanceOf(NotFoundException.class).hasMessage("Flash sale not found.");
        verifyNoInteractions(productRepository, inventoryService);
    }

    @Test
    void publishWithoutProductsIs400AndCreatesNoPools() {
        owned();
        given(productRepository.findByFlashSaleIdOrderByIdAsc(SALE_ID)).willReturn(List.of());

        assertThatThrownBy(() -> service.publish(ORGANISER, SALE_ID)).isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_SALE_CONFIGURATION));
        verifyNoInteractions(inventoryService);
        assertThat(flashSale.getStatus()).isEqualTo(FlashSaleStatus.DRAFT);
    }

    @Test
    void publishOfANonDraftIs409AndCreatesNoPools() {
        List<SaleProduct> products = List.of(product(11L, "Hoodie", 1));
        flashSale.cancel(NOW);
        owned();
        given(productRepository.findByFlashSaleIdOrderByIdAsc(SALE_ID)).willReturn(products);

        assertThatThrownBy(() -> service.publish(ORGANISER, SALE_ID)).isInstanceOfSatisfying(ConflictException.class,
                ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION));
        verifyNoInteractions(inventoryService);
    }

    @Test
    void aPoolCreationFailureIsPropagatedNotSwallowed() {
        owned();
        given(productRepository.findByFlashSaleIdOrderByIdAsc(SALE_ID))
                .willReturn(List.of(product(11L, "Hoodie", 50), product(12L, "Cap", 200)));
        InventoryPoolAlreadyExistsException failure = new InventoryPoolAlreadyExistsException();
        given(inventoryService.createPool(new NewInventoryPool(InventorySourceType.SALE_PRODUCT, 12L, 200)))
                .willThrow(failure);

        assertThatThrownBy(() -> service.publish(ORGANISER, SALE_ID)).isSameAs(failure);
    }

    @Test
    void cancellingAPublishedFlashSaleClosesThePoolsOfAllItsProducts() {
        List<SaleProduct> products = List.of(product(11L, "Hoodie", 50), product(12L, "Cap", 200));
        flashSale.publish(products.size(), NOW);
        owned();
        given(productRepository.findByFlashSaleIdOrderByIdAsc(SALE_ID)).willReturn(products);

        FlashSaleDetails result = service.cancel(ORGANISER, SALE_ID);

        assertThat(result.status()).isEqualTo(FlashSaleStatus.CANCELLED);
        InOrder order = inOrder(flashSaleRepository, productRepository, inventoryService);
        order.verify(flashSaleRepository).findByIdAndOrganiserIdForUpdate(SALE_ID, ORGANISER);
        order.verify(flashSaleRepository).flush();
        order.verify(productRepository).findByFlashSaleIdOrderByIdAsc(SALE_ID);
        order.verify(inventoryService).closePools(InventorySourceType.SALE_PRODUCT, List.of(11L, 12L));
    }

    @Test
    void cancellingADraftTouchesNoPools() {
        owned();

        assertThat(service.cancel(ORGANISER, SALE_ID).status()).isEqualTo(FlashSaleStatus.CANCELLED);
        verifyNoInteractions(inventoryService);
        verify(productRepository, never()).findByFlashSaleIdOrderByIdAsc(anyLong());
    }

    @Test
    void cancellingACancelledFlashSaleIs409AndClosesNothing() {
        flashSale.cancel(NOW);
        owned();

        assertThatThrownBy(() -> service.cancel(ORGANISER, SALE_ID)).isInstanceOfSatisfying(ConflictException.class,
                ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION));
        verify(inventoryService, never()).closePools(any(), anyCollection());
    }

    @Test
    void aPoolClosingFailureIsPropagatedNotSwallowed() {
        List<SaleProduct> products = List.of(product(11L, "Hoodie", 1));
        flashSale.publish(1, NOW);
        owned();
        given(productRepository.findByFlashSaleIdOrderByIdAsc(SALE_ID)).willReturn(products);
        IllegalStateException failure = new IllegalStateException("pool missing");
        given(inventoryService.closePools(any(), anyCollection())).willThrow(failure);

        assertThatThrownBy(() -> service.cancel(ORGANISER, SALE_ID)).isSameAs(failure);
    }
}
