package com.tixrush.tixrush_backend.catalog.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;

import com.tixrush.tixrush_backend.catalog.domain.FlashSale;
import com.tixrush.tixrush_backend.catalog.domain.FlashSaleStatus;
import com.tixrush.tixrush_backend.catalog.domain.SaleProduct;
import com.tixrush.tixrush_backend.catalog.domain.SaleStatus;
import com.tixrush.tixrush_backend.catalog.infrastructure.FlashSaleRepository;
import com.tixrush.tixrush_backend.catalog.infrastructure.SaleProductRepository;
import com.tixrush.tixrush_backend.inventory.application.InventoryPoolDetails;
import com.tixrush.tixrush_backend.inventory.application.InventoryService;
import com.tixrush.tixrush_backend.inventory.domain.InventoryPoolStatus;
import com.tixrush.tixrush_backend.inventory.domain.InventorySourceType;
import com.tixrush.tixrush_backend.shared.error.NotFoundException;

/**
 * T030: {@link PublicFlashSaleCatalogueService} with mocks and a fixed clock: filter mapping, one batch query for
 * products and one for {@code SALE_PRODUCT} pools, availability only from ACTIVE pools (closed or missing → 0), derived
 * status and serverTime. Runs against MySQL in {@code PublicFlashSaleCatalogueIT}.
 */
class PublicFlashSaleCatalogueServiceTest {

    private static final Instant NOW = Instant.parse("2030-02-01T00:00:00.123456789Z");
    private static final Instant NOW_MICROS = Instant.parse("2030-02-01T00:00:00.123456Z");

    private final FlashSaleRepository flashSaleRepository = mock(FlashSaleRepository.class);
    private final SaleProductRepository productRepository = mock(SaleProductRepository.class);
    private final InventoryService inventoryService = mock(InventoryService.class);
    private final PublicFlashSaleCatalogueService service = new PublicFlashSaleCatalogueService(flashSaleRepository,
            productRepository, inventoryService, Clock.fixed(NOW, ZoneOffset.UTC));

    private static FlashSale flashSale(long id) {
        FlashSale flashSale = new FlashSale(7L, "Drop " + id, null, Instant.parse("2030-01-15T00:00:00Z"),
                Instant.parse("2030-02-15T00:00:00Z"), Instant.parse("2029-12-01T00:00:00Z"));
        ReflectionTestUtils.setField(flashSale, "id", id);
        return flashSale;
    }

    private static SaleProduct product(FlashSale flashSale, long id, String name, String description) {
        SaleProduct product = new SaleProduct(flashSale, name, description, new BigDecimal("999.90"), 100, 2,
                Instant.parse("2029-12-01T01:00:00Z"));
        ReflectionTestUtils.setField(product, "id", id);
        return product;
    }

    private static InventoryPoolDetails pool(long productId, int available, InventoryPoolStatus status) {
        return new InventoryPoolDetails(productId * 10, InventorySourceType.SALE_PRODUCT, productId, 100, available, 0,
                100 - available, status, NOW, NOW);
    }

    private static void setStatus(FlashSale flashSale, FlashSaleStatus status) {
        ReflectionTestUtils.setField(flashSale, "status", status);
    }

    @Test
    void listLoadsOnePageThenAllProductsAndAllSaleProductPoolsInOneQueryEach() {
        FlashSale onSale = flashSale(1L);
        FlashSale soldOut = flashSale(2L);
        List<SaleProduct> products = List.of(product(onSale, 11L, "Hoodie", "Black, unisex"),
                product(onSale, 12L, "Cap", null), product(soldOut, 21L, "Poster", null));
        setStatus(onSale, FlashSaleStatus.PUBLISHED);
        setStatus(soldOut, FlashSaleStatus.PUBLISHED);
        given(flashSaleRepository.findPublicPage(anyString(), any(), any()))
                .willReturn(new PageImpl<>(List.of(onSale, soldOut), PageRequest.of(0, 20), 2));
        given(productRepository.findByFlashSaleIdInOrderByFlashSaleIdAscIdAsc(List.of(1L, 2L))).willReturn(products);
        given(inventoryService.findPools(InventorySourceType.SALE_PRODUCT, List.of(11L, 12L, 21L))).willReturn(Map.of(
                11L, pool(11L, 0, InventoryPoolStatus.ACTIVE), 12L, pool(12L, 5, InventoryPoolStatus.ACTIVE),
                21L, pool(21L, 0, InventoryPoolStatus.ACTIVE)));

        PublicFlashSaleView.PageResult result = service.list(null, 0, 20);

        verify(flashSaleRepository).findPublicPage("ANY", NOW_MICROS, PageRequest.of(0, 20));
        assertThat(result.serverTime()).isEqualTo(NOW_MICROS);
        assertThat(result.flashSales().getTotalElements()).isEqualTo(2);
        PublicFlashSaleView first = result.flashSales().getContent().get(0);
        assertThat(first.saleStatus()).as("one product sold out, the other not").isEqualTo(SaleStatus.ON_SALE);
        assertThat(first.status()).isEqualTo(FlashSaleStatus.PUBLISHED);
        assertThat(first.products()).extracting(PublicFlashSaleView.Product::availableQuantity).containsExactly(0, 5);
        assertThat(first.products()).extracting(PublicFlashSaleView.Product::description)
                .containsExactly("Black, unisex", null);
        assertThat(first.products().get(0).price()).isEqualByComparingTo("999.90");
        assertThat(first.products().get(0).perUserLimit()).isEqualTo(2);
        assertThat(result.flashSales().getContent().get(1).saleStatus()).isEqualTo(SaleStatus.SOLD_OUT);
    }

    @Test
    void theStatusFilterIsPassedToTheDatabaseQueryByName() {
        given(flashSaleRepository.findPublicPage(anyString(), any(), any()))
                .willReturn(new PageImpl<>(List.of(), PageRequest.of(1, 5), 0));

        for (SaleStatus filter : EnumSet.of(SaleStatus.UPCOMING, SaleStatus.ON_SALE, SaleStatus.SOLD_OUT,
                SaleStatus.ENDED)) {
            service.list(filter, 1, 5);
            verify(flashSaleRepository).findPublicPage(filter.name(), NOW_MICROS, PageRequest.of(1, 5));
        }
        // An empty page needs neither products nor pools.
        verify(productRepository, never()).findByFlashSaleIdInOrderByFlashSaleIdAscIdAsc(anyCollection());
    }

    @Test
    void cancelledIsNotAListFilter() {
        assertThatThrownBy(() -> service.list(SaleStatus.CANCELLED, 0, 20))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(flashSaleRepository);
    }

    @Test
    void detailShowsPublishedAndCancelledFlashSalesOnly() {
        given(flashSaleRepository.findByIdAndStatusIn(eq(5L), any())).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(5L)).isInstanceOf(NotFoundException.class)
                .hasMessage("Flash sale not found.");
        verify(flashSaleRepository).findByIdAndStatusIn(5L,
                EnumSet.of(FlashSaleStatus.PUBLISHED, FlashSaleStatus.CANCELLED));
        verifyNoInteractions(productRepository, inventoryService);
    }

    @Test
    void aCancelledFlashSaleIsCancelledWithNothingAvailableFromItsClosedPools() {
        FlashSale flashSale = flashSale(3L);
        SaleProduct hoodie = product(flashSale, 31L, "Hoodie", null);
        setStatus(flashSale, FlashSaleStatus.CANCELLED);
        given(flashSaleRepository.findByIdAndStatusIn(eq(3L), any())).willReturn(Optional.of(flashSale));
        given(productRepository.findByFlashSaleIdInOrderByFlashSaleIdAscIdAsc(List.of(3L))).willReturn(List.of(hoodie));
        given(inventoryService.findPools(InventorySourceType.SALE_PRODUCT, List.of(31L)))
                .willReturn(Map.of(31L, pool(31L, 80, InventoryPoolStatus.CLOSED)));

        PublicFlashSaleView.Detail detail = service.get(3L);

        assertThat(detail.flashSale().status()).isEqualTo(FlashSaleStatus.CANCELLED);
        assertThat(detail.flashSale().saleStatus()).isEqualTo(SaleStatus.CANCELLED);
        assertThat(detail.flashSale().products()).extracting(PublicFlashSaleView.Product::availableQuantity)
                .containsExactly(0);
        assertThat(detail.serverTime()).isEqualTo(NOW_MICROS);
    }

    @Test
    void aMissingPoolIsReportedAsNothingAvailableNeverAsTheSellableQuantity() {
        FlashSale flashSale = flashSale(4L);
        SaleProduct hoodie = product(flashSale, 41L, "Hoodie", null);
        setStatus(flashSale, FlashSaleStatus.PUBLISHED);
        given(flashSaleRepository.findByIdAndStatusIn(eq(4L), any())).willReturn(Optional.of(flashSale));
        given(productRepository.findByFlashSaleIdInOrderByFlashSaleIdAscIdAsc(List.of(4L))).willReturn(List.of(hoodie));
        given(inventoryService.findPools(any(), anyCollection())).willReturn(Map.of());

        PublicFlashSaleView view = service.get(4L).flashSale();

        assertThat(view.products()).extracting(PublicFlashSaleView.Product::availableQuantity).containsExactly(0);
        assertThat(view.saleStatus()).isEqualTo(SaleStatus.SOLD_OUT);
        verify(inventoryService).findPools(InventorySourceType.SALE_PRODUCT, List.of(41L));
    }

    @Test
    void aFlashSaleWithoutProductsHasNoStock() {
        FlashSale flashSale = flashSale(6L);
        setStatus(flashSale, FlashSaleStatus.PUBLISHED);
        given(flashSaleRepository.findByIdAndStatusIn(anyLong(), any())).willReturn(Optional.of(flashSale));
        given(productRepository.findByFlashSaleIdInOrderByFlashSaleIdAscIdAsc(List.of(6L))).willReturn(List.of());
        given(inventoryService.findPools(any(), anyCollection())).willReturn(Map.of());

        PublicFlashSaleView view = service.get(6L).flashSale();
        assertThat(view.products()).isEmpty();
        assertThat(view.saleStatus()).isEqualTo(SaleStatus.SOLD_OUT);
    }
}
