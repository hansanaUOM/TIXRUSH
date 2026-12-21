package com.tixrush.tixrush_backend.catalog.application;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tixrush.tixrush_backend.catalog.domain.FlashSale;
import com.tixrush.tixrush_backend.catalog.domain.FlashSaleStatus;
import com.tixrush.tixrush_backend.catalog.domain.SaleProduct;
import com.tixrush.tixrush_backend.catalog.infrastructure.FlashSaleRepository;
import com.tixrush.tixrush_backend.catalog.infrastructure.SaleProductRepository;
import com.tixrush.tixrush_backend.inventory.application.InventoryService;
import com.tixrush.tixrush_backend.inventory.application.NewInventoryPool;
import com.tixrush.tixrush_backend.inventory.domain.InventorySourceType;
import com.tixrush.tixrush_backend.shared.error.NotFoundException;

/**
 * Flash-sale lifecycle (T028, plan §4.4): publish (DRAFT → PUBLISHED, one {@code SALE_PRODUCT} inventory pool per
 * product) and cancel (DRAFT/PUBLISHED → CANCELLED, the pools closed). The flash-sale counterpart of
 * {@link EventLifecycleService}, with exactly the same structure and guarantees; see that class for the reasoning.
 *
 * <p>Each method is one {@code @Transactional} unit: lock the owned flash sale
 * ({@link FlashSaleRepository#findByIdAndOrganiserIdForUpdate}, the lock every T025 flash-sale edit/delete and product
 * mutation takes first; missing and foreign flash sales → the same {@code 404} "Flash sale not found.") → read the
 * products under the lock → {@link FlashSale#publish} / {@link FlashSale#cancel} → flush → {@link InventoryService}
 * ({@code createPool(SALE_PRODUCT, productId, sellableQuantity)} per product, or {@code closePools(SALE_PRODUCT,
 * productIds)} when a PUBLISHED flash sale is cancelled). The inventory methods join this transaction
 * ({@code REQUIRED}) and their exceptions are never caught here, so the status change and every pool change commit
 * together or not at all. Catalog uses only inventory's public application service (decision D-03).
 */
@Service
public class FlashSaleLifecycleService {

    private static final Logger log = LoggerFactory.getLogger(FlashSaleLifecycleService.class);

    private final FlashSaleRepository flashSaleRepository;
    private final SaleProductRepository productRepository;
    private final InventoryService inventoryService;
    private final Clock clock;

    public FlashSaleLifecycleService(FlashSaleRepository flashSaleRepository, SaleProductRepository productRepository,
            InventoryService inventoryService, Clock clock) {
        this.flashSaleRepository = flashSaleRepository;
        this.productRepository = productRepository;
        this.inventoryService = inventoryService;
        this.clock = clock;
    }

    /**
     * Publishes one of the organiser's own DRAFT flash sales and provisions one ACTIVE pool per product
     * ({@code total = available = sellable quantity}).
     */
    @Transactional
    public FlashSaleDetails publish(long organiserId, long flashSaleId) {
        FlashSale flashSale = lockOwnedFlashSale(organiserId, flashSaleId);
        List<SaleProduct> products = productRepository.findByFlashSaleIdOrderByIdAsc(flashSaleId);
        flashSale.publish(products.size(), Instant.now(clock));
        flashSaleRepository.flush();
        for (SaleProduct product : products) {
            inventoryService.createPool(new NewInventoryPool(InventorySourceType.SALE_PRODUCT, product.getId(),
                    product.getSellableQuantity()));
        }
        log.info("Flash sale id={} published by organiser id={} with {} inventory pools", flashSaleId, organiserId,
                products.size());
        return FlashSaleDetails.from(flashSale);
    }

    /**
     * Cancels one of the organiser's own DRAFT or PUBLISHED flash sales; if it was published, closes the pools of all
     * its products (counters unchanged). A draft has no pools, so none are touched.
     */
    @Transactional
    public FlashSaleDetails cancel(long organiserId, long flashSaleId) {
        FlashSale flashSale = lockOwnedFlashSale(organiserId, flashSaleId);
        FlashSaleStatus previous = flashSale.cancel(Instant.now(clock));
        flashSaleRepository.flush();
        int closed = 0;
        if (previous == FlashSaleStatus.PUBLISHED) {
            List<Long> productIds = productRepository.findByFlashSaleIdOrderByIdAsc(flashSaleId).stream()
                    .map(SaleProduct::getId).toList();
            closed = inventoryService.closePools(InventorySourceType.SALE_PRODUCT, productIds);
        }
        log.info("Flash sale id={} cancelled by organiser id={} (was {}; {} inventory pools closed)", flashSaleId,
                organiserId, previous, closed);
        return FlashSaleDetails.from(flashSale);
    }

    private FlashSale lockOwnedFlashSale(long organiserId, long flashSaleId) {
        return flashSaleRepository.findByIdAndOrganiserIdForUpdate(flashSaleId, organiserId)
                .orElseThrow(() -> new NotFoundException(OrganiserFlashSaleService.FLASH_SALE_NOT_FOUND_DETAIL));
    }
}
