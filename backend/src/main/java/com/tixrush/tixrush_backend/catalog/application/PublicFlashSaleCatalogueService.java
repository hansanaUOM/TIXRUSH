package com.tixrush.tixrush_backend.catalog.application;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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
 * The public flash-sale catalogue (T030, FR-08): published flash sales with their products, current availability and
 * derived {@link SaleStatus}. Read-only; no authentication (public GET route). The flash-sale counterpart of
 * {@link PublicEventCatalogueService}, with the same rules.
 *
 * <p><b>Visibility.</b> The list shows PUBLISHED flash sales only. The detail also shows a CANCELLED flash sale
 * (saleStatus CANCELLED, every product with {@code availableQuantity 0}); a DRAFT or missing flash sale is the same
 * {@code 404} "Flash sale not found.".
 *
 * <p><b>Queries</b> — a fixed number, whatever the page size or number of products (no N+1):
 * <ol>
 *   <li>the page of flash sales, filtered, ordered and paginated by MySQL ({@link FlashSaleRepository#findPublicPage}),
 *       plus its count query;</li>
 *   <li>all products of those flash sales in one query
 *       ({@link SaleProductRepository#findByFlashSaleIdInOrderByFlashSaleIdAscIdAsc});</li>
 *   <li>all their {@code SALE_PRODUCT} pools in one query through the inventory module's public service
 *       ({@link InventoryService#findPools}).</li>
 * </ol>
 * The detail uses one query for each of the three. Everything is assembled in memory; mapping touches no lazy
 * association.
 *
 * <p><b>Availability</b> comes only from the pools: {@code available_quantity} of the product's ACTIVE pool. A CLOSED
 * pool (cancelled sale) counts as {@code 0}. A published product without a pool is a data inconsistency: it is reported
 * as {@code 0} (fail closed; the sellable quantity is never used as a stand-in) and logged as a warning; the list
 * filter treats it the same way. {@code serverTime} is the injected {@code Clock}'s time (UTC, microseconds) at which
 * every status in the response was derived.
 */
@Service
public class PublicFlashSaleCatalogueService {

    private static final Logger log = LoggerFactory.getLogger(PublicFlashSaleCatalogueService.class);
    private static final EnumSet<FlashSaleStatus> PUBLIC_DETAIL_STATUSES =
            EnumSet.of(FlashSaleStatus.PUBLISHED, FlashSaleStatus.CANCELLED);

    private final FlashSaleRepository flashSaleRepository;
    private final SaleProductRepository productRepository;
    private final InventoryService inventoryService;
    private final Clock clock;

    public PublicFlashSaleCatalogueService(FlashSaleRepository flashSaleRepository,
            SaleProductRepository productRepository, InventoryService inventoryService, Clock clock) {
        this.flashSaleRepository = flashSaleRepository;
        this.productRepository = productRepository;
        this.inventoryService = inventoryService;
        this.clock = clock;
    }

    /**
     * One page of published flash sales, oldest first.
     *
     * @param saleStatus derived status to filter by ({@code UPCOMING}, {@code ON_SALE}, {@code SOLD_OUT},
     *                   {@code ENDED}), or {@code null} for all published flash sales
     * @param page       0-based page (validated by the caller)
     * @param size       page size (validated by the caller)
     */
    @Transactional(readOnly = true)
    public PublicFlashSaleView.PageResult list(SaleStatus saleStatus, int page, int size) {
        if (saleStatus == SaleStatus.CANCELLED) {
            throw new IllegalArgumentException("cancelled flash sales are never listed");
        }
        Instant now = now();
        Page<FlashSale> flashSales = flashSaleRepository.findPublicPage(
                saleStatus == null ? FlashSaleRepository.ANY_SALE_STATUS : saleStatus.name(), now,
                PageRequest.of(page, size));
        List<Long> flashSaleIds = flashSales.getContent().stream().map(FlashSale::getId).toList();
        Map<Long, List<SaleProduct>> products = productsByFlashSale(flashSaleIds);
        Map<Long, InventoryPoolDetails> pools = pools(products);
        return new PublicFlashSaleView.PageResult(flashSales.map(
                flashSale -> view(flashSale, products.getOrDefault(flashSale.getId(), List.of()), pools, now)), now);
    }

    /** A published or cancelled flash sale; {@code 404} for a draft or a missing flash sale. */
    @Transactional(readOnly = true)
    public PublicFlashSaleView.Detail get(long flashSaleId) {
        Instant now = now();
        FlashSale flashSale = flashSaleRepository.findByIdAndStatusIn(flashSaleId, PUBLIC_DETAIL_STATUSES)
                .orElseThrow(() -> new NotFoundException(OrganiserFlashSaleService.FLASH_SALE_NOT_FOUND_DETAIL));
        Map<Long, List<SaleProduct>> products = productsByFlashSale(List.of(flashSaleId));
        Map<Long, InventoryPoolDetails> pools = pools(products);
        return new PublicFlashSaleView.Detail(
                view(flashSale, products.getOrDefault(flashSaleId, List.of()), pools, now), now);
    }

    private Instant now() {
        return Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
    }

    private Map<Long, List<SaleProduct>> productsByFlashSale(List<Long> flashSaleIds) {
        Map<Long, List<SaleProduct>> byFlashSale = new LinkedHashMap<>();
        if (flashSaleIds.isEmpty()) {
            return byFlashSale;
        }
        for (SaleProduct product : productRepository.findByFlashSaleIdInOrderByFlashSaleIdAscIdAsc(flashSaleIds)) {
            // getFlashSale() is a proxy or an already-loaded entity; getId() never triggers a query.
            byFlashSale.computeIfAbsent(product.getFlashSale().getId(), id -> new ArrayList<>()).add(product);
        }
        return byFlashSale;
    }

    private Map<Long, InventoryPoolDetails> pools(Map<Long, List<SaleProduct>> products) {
        List<Long> productIds = products.values().stream().flatMap(List::stream).map(SaleProduct::getId).toList();
        return inventoryService.findPools(InventorySourceType.SALE_PRODUCT, productIds);
    }

    private PublicFlashSaleView view(FlashSale flashSale, List<SaleProduct> products,
            Map<Long, InventoryPoolDetails> pools, Instant now) {
        List<PublicFlashSaleView.Product> views = new ArrayList<>(products.size());
        boolean anyStockAvailable = false;
        for (SaleProduct product : products) {
            int available = availableQuantity(flashSale, product, pools.get(product.getId()));
            anyStockAvailable |= available > 0;
            views.add(new PublicFlashSaleView.Product(product.getId(), product.getName(), product.getDescription(),
                    product.getPrice(), product.getPerUserLimit(), available));
        }
        SaleStatus saleStatus = SaleStatus.derive(flashSale.getStatus() == FlashSaleStatus.CANCELLED,
                flashSale.getSaleStartsAt(), flashSale.getSaleEndsAt(), anyStockAvailable, now);
        return new PublicFlashSaleView(flashSale.getId(), flashSale.getTitle(), flashSale.getDescription(),
                flashSale.getSaleStartsAt(), flashSale.getSaleEndsAt(), flashSale.getStatus(), saleStatus, views);
    }

    private static int availableQuantity(FlashSale flashSale, SaleProduct product, InventoryPoolDetails pool) {
        if (pool == null) {
            log.warn("Public catalogue: no inventory pool for sale product id={} of {} flash sale id={}; "
                    + "reported as 0 available", product.getId(), flashSale.getStatus(), flashSale.getId());
            return 0;
        }
        return pool.status() == InventoryPoolStatus.ACTIVE ? pool.availableQuantity() : 0;
    }
}
