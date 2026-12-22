package com.tixrush.tixrush_backend.catalog.infrastructure;

import java.time.Instant;
import java.util.Collection;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.tixrush.tixrush_backend.catalog.domain.FlashSale;
import com.tixrush.tixrush_backend.catalog.domain.FlashSaleStatus;

/**
 * Persistence for {@link FlashSale} (T024), with the same ownership conventions as {@link EventRepository}. Internal to
 * the catalog module: other modules use catalog's application services, never this repository (decision D-03).
 */
public interface FlashSaleRepository extends JpaRepository<FlashSale, Long> {

    /**
     * A flash sale only if it belongs to the given organiser. Ownership is part of the query, so a flash sale of another
     * organiser is indistinguishable from a missing one (404, existence not revealed; T025).
     */
    Optional<FlashSale> findByIdAndOrganiserId(long id, long organiserId);

    /**
     * Like {@link #findByIdAndOrganiserId}, and locks the row until the transaction ends ({@code SELECT ... FOR
     * UPDATE}); requires an active transaction. For T025's edits and product mutations and T028's publish/cancel, for
     * the reason given at {@link EventRepository#findByIdAndOrganiserIdForUpdate}: changes to one flash sale and its
     * products are serialised with its lifecycle changes, so each sees the committed status.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM FlashSale s WHERE s.id = :id AND s.organiserId = :organiserId")
    Optional<FlashSale> findByIdAndOrganiserIdForUpdate(@Param("id") long id, @Param("organiserId") long organiserId);

    /**
     * One organiser's flash sales, paginated by MySQL in a deterministic order (oldest first, plan §5.1); served by
     * {@code idx_flash_sales_organiser_id}. Callers should pass an unsorted pageable.
     */
    Page<FlashSale> findByOrganiserIdOrderByIdAsc(long organiserId, Pageable pageable);

    /** {@link #findPublicPage} filter value meaning "every published flash sale". */
    String ANY_SALE_STATUS = "ANY";

    /**
     * One page of the public flash-sale catalogue (T030): PUBLISHED flash sales only, oldest first (ascending id),
     * paginated and counted by MySQL, optionally filtered by the <b>derived</b> sale status, evaluated in SQL with the
     * rules of {@code SaleStatus.derive} at {@code now} &mdash; the flash-sale counterpart of
     * {@link EventRepository#findPublicPage}: {@code UPCOMING} {@code now < sale_starts_at}; {@code ENDED}
     * {@code now >= sale_ends_at}; within the window {@code ON_SALE} if at least one of the flash sale's products has an
     * ACTIVE {@code SALE_PRODUCT} pool with {@code available_quantity > 0}, else {@code SOLD_OUT} (a missing pool counts
     * as no stock, like the read path).
     *
     * <p>The stock test is a read-only {@code EXISTS} over the inventory module's {@code inventory_pools} table, scoped
     * to {@code source_type = 'SALE_PRODUCT'} (plan decision D-26, applied to flash sales). It never writes and catalog
     * code never uses inventory's entities or repository.
     *
     * @param saleStatus {@value #ANY_SALE_STATUS}, {@code UPCOMING}, {@code ON_SALE}, {@code SOLD_OUT} or {@code ENDED}
     * @param now        current time, truncated to microseconds (UTC)
     * @param pageable   unsorted page request (the order is fixed)
     */
    @Query(value = """
            SELECT s.* FROM flash_sales s
            WHERE s.status = 'PUBLISHED'
              AND (:saleStatus = 'ANY'
                OR (:saleStatus = 'UPCOMING' AND s.sale_starts_at > :now)
                OR (:saleStatus = 'ENDED' AND s.sale_ends_at <= :now)
                OR (:saleStatus IN ('ON_SALE', 'SOLD_OUT') AND s.sale_starts_at <= :now AND s.sale_ends_at > :now
                    AND (:saleStatus = 'ON_SALE') = EXISTS (
                        SELECT 1 FROM sale_products sp
                        JOIN inventory_pools p ON p.source_type = 'SALE_PRODUCT' AND p.source_id = sp.id
                        WHERE sp.flash_sale_id = s.id AND p.status = 'ACTIVE' AND p.available_quantity > 0)))
            ORDER BY s.id""",
            countQuery = """
            SELECT COUNT(*) FROM flash_sales s
            WHERE s.status = 'PUBLISHED'
              AND (:saleStatus = 'ANY'
                OR (:saleStatus = 'UPCOMING' AND s.sale_starts_at > :now)
                OR (:saleStatus = 'ENDED' AND s.sale_ends_at <= :now)
                OR (:saleStatus IN ('ON_SALE', 'SOLD_OUT') AND s.sale_starts_at <= :now AND s.sale_ends_at > :now
                    AND (:saleStatus = 'ON_SALE') = EXISTS (
                        SELECT 1 FROM sale_products sp
                        JOIN inventory_pools p ON p.source_type = 'SALE_PRODUCT' AND p.source_id = sp.id
                        WHERE sp.flash_sale_id = s.id AND p.status = 'ACTIVE' AND p.available_quantity > 0)))""",
            nativeQuery = true)
    Page<FlashSale> findPublicPage(@Param("saleStatus") String saleStatus, @Param("now") Instant now,
            Pageable pageable);

    /**
     * A flash sale only if its lifecycle status is one of {@code statuses} (T030 public detail: PUBLISHED or CANCELLED,
     * so a draft is indistinguishable from a missing flash sale).
     */
    Optional<FlashSale> findByIdAndStatusIn(long id, Collection<FlashSaleStatus> statuses);
}
