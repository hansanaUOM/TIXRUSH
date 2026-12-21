package com.tixrush.tixrush_backend.catalog.application;

import java.time.Clock;
import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tixrush.tixrush_backend.catalog.domain.FlashSale;
import com.tixrush.tixrush_backend.catalog.domain.SaleProduct;
import com.tixrush.tixrush_backend.catalog.infrastructure.FlashSaleRepository;
import com.tixrush.tixrush_backend.catalog.infrastructure.SaleProductRepository;
import com.tixrush.tixrush_backend.shared.error.NotFoundException;

/**
 * Products of an organiser's draft flash sale (T025, FR-06/07): create, replace and delete. The flash-sale counterpart
 * of {@link OrganiserTicketCategoryService}, following the same steps in one short transaction each:
 * <ol>
 *   <li><b>Lock the owned parent flash sale</b> with {@link FlashSaleRepository#findByIdAndOrganiserIdForUpdate}
 *       (owner-scoped {@code SELECT ... FOR UPDATE}, the same lock the flash-sale edit/delete take). The lock is held
 *       until commit, so the flash sale's status cannot change between the draft check and the commit: a concurrent
 *       publish/cancel (T028) waits for this transaction, or this transaction waits for it and then sees the new status.
 *       Product mutations of one flash sale, and a concurrent deletion of the flash sale, are serialised by it too.</li>
 *   <li>For update/delete, load the product <b>within that flash sale</b>
 *       ({@link SaleProductRepository#findByIdAndFlashSaleId}).</li>
 *   <li>Apply the domain rules on the locked flash sale: draft only ({@code 409 INVALID_STATE_TRANSITION}), value
 *       rules.</li>
 * </ol>
 *
 * <p>Product names are <b>not</b> unique within a flash sale (T024 decision), so there is no duplicate-name check or
 * mapping here.
 *
 * <p><b>Not found:</b> creating on a missing or foreign flash sale → {@code 404} "Flash sale not found." Updating or
 * deleting → one identical {@code 404} {@value #PRODUCT_NOT_FOUND_DETAIL} whether the flash sale is missing, belongs to
 * another organiser, or the product is missing or belongs to another flash sale. Existence is checked before the draft
 * rule, so a {@code 409} only ever concerns the caller's own resource.
 */
@Service
public class OrganiserSaleProductService {

    static final String PRODUCT_NOT_FOUND_DETAIL = "Sale product not found.";

    private static final Logger log = LoggerFactory.getLogger(OrganiserSaleProductService.class);

    private final FlashSaleRepository flashSaleRepository;
    private final SaleProductRepository productRepository;
    private final Clock clock;

    public OrganiserSaleProductService(FlashSaleRepository flashSaleRepository, SaleProductRepository productRepository,
            Clock clock) {
        this.flashSaleRepository = flashSaleRepository;
        this.productRepository = productRepository;
        this.clock = clock;
    }

    /** Adds a product to one of the organiser's own draft flash sales. */
    @Transactional
    public SaleProductDetails create(long organiserId, long flashSaleId, SaleProductDraft draft) {
        FlashSale flashSale = flashSaleRepository.findByIdAndOrganiserIdForUpdate(flashSaleId, organiserId)
                .orElseThrow(() -> new NotFoundException(OrganiserFlashSaleService.FLASH_SALE_NOT_FOUND_DETAIL));
        SaleProduct product = productRepository.saveAndFlush(new SaleProduct(flashSale, draft.name(),
                draft.description(), draft.price(), draft.sellableQuantity(), draft.perUserLimit(),
                Instant.now(clock)));
        log.info("Sale product id={} created for flash sale id={} by organiser id={}", product.getId(), flashSaleId,
                organiserId);
        return SaleProductDetails.from(product);
    }

    /** Replaces the values of a product of one of the organiser's own draft flash sales. */
    @Transactional
    public SaleProductDetails update(long organiserId, long flashSaleId, long productId, SaleProductDraft draft) {
        SaleProduct product = lockFlashSaleAndFindProduct(organiserId, flashSaleId, productId);
        product.update(draft.name(), draft.description(), draft.price(), draft.sellableQuantity(),
                draft.perUserLimit(), Instant.now(clock));
        productRepository.flush();
        log.info("Sale product id={} of flash sale id={} updated by organiser id={}", productId, flashSaleId,
                organiserId);
        return SaleProductDetails.from(product);
    }

    /** Deletes a product of one of the organiser's own draft flash sales. */
    @Transactional
    public void delete(long organiserId, long flashSaleId, long productId) {
        SaleProduct product = lockFlashSaleAndFindProduct(organiserId, flashSaleId, productId);
        product.getFlashSale().requireDraft();
        productRepository.delete(product);
        productRepository.flush();
        log.info("Sale product id={} of flash sale id={} deleted by organiser id={}", productId, flashSaleId,
                organiserId);
    }

    /**
     * Locks the owned flash sale, then finds the product within it. The product's {@code getFlashSale()} is then the
     * locked instance (same persistence context), so its draft check reads the locked status.
     */
    private SaleProduct lockFlashSaleAndFindProduct(long organiserId, long flashSaleId, long productId) {
        flashSaleRepository.findByIdAndOrganiserIdForUpdate(flashSaleId, organiserId)
                .orElseThrow(OrganiserSaleProductService::productNotFound);
        return productRepository.findByIdAndFlashSaleId(productId, flashSaleId)
                .orElseThrow(OrganiserSaleProductService::productNotFound);
    }

    private static NotFoundException productNotFound() {
        return new NotFoundException(PRODUCT_NOT_FOUND_DETAIL);
    }
}
