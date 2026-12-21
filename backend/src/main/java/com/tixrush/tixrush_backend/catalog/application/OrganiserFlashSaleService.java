package com.tixrush.tixrush_backend.catalog.application;

import java.time.Clock;
import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tixrush.tixrush_backend.catalog.domain.FlashSale;
import com.tixrush.tixrush_backend.catalog.infrastructure.FlashSaleRepository;
import com.tixrush.tixrush_backend.catalog.infrastructure.SaleProductRepository;
import com.tixrush.tixrush_backend.shared.error.NotFoundException;

/**
 * Organiser flash-sale drafts (T025, FR-05/06/09): create, list, view, edit and delete the caller's own flash sales.
 * The flash-sale counterpart of {@link OrganiserEventService}, with the same conventions.
 *
 * <p>Callers are already authorised as {@code ORGANISER} by the URL rule on {@code /api/v1/organiser/**}; the
 * {@code organiserId} passed in is always the authenticated user ({@code CurrentUser}), never client input. Every lookup
 * is owner-scoped in the query itself, so a flash sale of another organiser and a missing one produce the same
 * {@code 404 NOT_FOUND} with the same message ({@value #FLASH_SALE_NOT_FOUND_DETAIL}).
 *
 * <p>Business rules live in {@link FlashSale}: new flash sales are DRAFT; the sale must end after it starts
 * ({@code 400 INVALID_SALE_CONFIGURATION}, the rule shared with events); only drafts can be edited or deleted
 * ({@code 409 INVALID_STATE_TRANSITION}). Each operation is one short transaction. Edits and deletion lock the flash
 * sale row first ({@link FlashSaleRepository#findByIdAndOrganiserIdForUpdate}) and keep the lock until commit, so they
 * are serialised with product mutations ({@link OrganiserSaleProductService}) and with the future publish/cancel (T028).
 * Ownership is checked before the status, so another organiser's flash sale is a {@code 404} whatever its status.
 */
@Service
public class OrganiserFlashSaleService {

    static final String FLASH_SALE_NOT_FOUND_DETAIL = "Flash sale not found.";

    private static final Logger log = LoggerFactory.getLogger(OrganiserFlashSaleService.class);

    private final FlashSaleRepository flashSaleRepository;
    private final SaleProductRepository productRepository;
    private final Clock clock;

    public OrganiserFlashSaleService(FlashSaleRepository flashSaleRepository, SaleProductRepository productRepository,
            Clock clock) {
        this.flashSaleRepository = flashSaleRepository;
        this.productRepository = productRepository;
        this.clock = clock;
    }

    /** Creates a DRAFT flash sale owned by {@code organiserId}. */
    @Transactional
    public FlashSaleDetails create(long organiserId, FlashSaleDraft draft) {
        FlashSale flashSale = flashSaleRepository.save(new FlashSale(organiserId, draft.title(), draft.description(),
                draft.saleStartsAt(), draft.saleEndsAt(), Instant.now(clock)));
        log.info("Flash sale id={} created by organiser id={}", flashSale.getId(), organiserId);
        return FlashSaleDetails.from(flashSale);
    }

    /**
     * The organiser's own flash sales, paginated by the database, oldest first (as events). Products are not loaded.
     *
     * @param page 0-based page number (validated by the caller)
     * @param size page size (validated by the caller)
     */
    @Transactional(readOnly = true)
    public Page<FlashSaleDetails> list(long organiserId, int page, int size) {
        return flashSaleRepository.findByOrganiserIdOrderByIdAsc(organiserId, PageRequest.of(page, size))
                .map(FlashSaleDetails::from);
    }

    /**
     * One of the organiser's own flash sales with its products (oldest first); {@code 404} if missing or owned by
     * someone else. Two queries in one read-only transaction: the flash sale, then its products by flash-sale id.
     */
    @Transactional(readOnly = true)
    public FlashSaleWithProducts get(long organiserId, long flashSaleId) {
        FlashSale flashSale = flashSaleRepository.findByIdAndOrganiserId(flashSaleId, organiserId)
                .orElseThrow(OrganiserFlashSaleService::notFound);
        return new FlashSaleWithProducts(FlashSaleDetails.from(flashSale),
                productRepository.findByFlashSaleIdOrderByIdAsc(flashSaleId).stream().map(SaleProductDetails::from)
                        .toList());
    }

    /** Replaces the editable details of one of the organiser's own DRAFT flash sales. */
    @Transactional
    public FlashSaleDetails update(long organiserId, long flashSaleId, FlashSaleDraft draft) {
        FlashSale flashSale = lockOwned(organiserId, flashSaleId);
        flashSale.updateDraft(draft.title(), draft.description(), draft.saleStartsAt(), draft.saleEndsAt(),
                Instant.now(clock));
        flashSaleRepository.flush();
        log.info("Flash sale id={} updated by organiser id={}", flashSaleId, organiserId);
        return FlashSaleDetails.from(flashSale);
    }

    /**
     * Deletes one of the organiser's own DRAFT flash sales together with its products (the products first:
     * {@code fk_sale_products_flash_sale} has no cascade). A draft has no inventory, reservations or orders yet
     * (those exist only after publication, T026/T028), so nothing else references it.
     */
    @Transactional
    public void delete(long organiserId, long flashSaleId) {
        FlashSale flashSale = lockOwned(organiserId, flashSaleId);
        flashSale.requireDraft();
        int products = productRepository.deleteByFlashSaleId(flashSaleId);
        flashSaleRepository.delete(flashSale);
        flashSaleRepository.flush();
        log.info("Flash sale id={} and its {} product(s) deleted by organiser id={}", flashSaleId, products,
                organiserId);
    }

    private FlashSale lockOwned(long organiserId, long flashSaleId) {
        return flashSaleRepository.findByIdAndOrganiserIdForUpdate(flashSaleId, organiserId)
                .orElseThrow(OrganiserFlashSaleService::notFound);
    }

    private static NotFoundException notFound() {
        return new NotFoundException(FLASH_SALE_NOT_FOUND_DETAIL);
    }
}
