package com.tixrush.tixrush_backend.catalog.infrastructure;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.tixrush.tixrush_backend.catalog.domain.SaleProduct;

/**
 * Persistence for {@link SaleProduct} (T024). Internal to the catalog module (decision D-03). Product names are not
 * unique within a flash sale, so there is no duplicate-name failure to handle here (unlike
 * {@link TicketCategoryRepository}).
 */
public interface SaleProductRepository extends JpaRepository<SaleProduct, Long> {

    /**
     * All products of one flash sale, oldest first (a flash sale has few products, so no pagination); served by
     * {@code idx_sale_products_flash_sale_id}. One query per flash sale, never one per product.
     */
    List<SaleProduct> findByFlashSaleIdOrderByIdAsc(long flashSaleId);

    /**
     * A product only if it belongs to the given flash sale. The flash sale is part of the query, so a product of
     * another flash sale (possibly another organiser's) is indistinguishable from a missing one. Callers check that the
     * flash sale itself is the caller's first.
     */
    Optional<SaleProduct> findByIdAndFlashSaleId(long id, long flashSaleId);

    /**
     * Deletes all products of one flash sale with a single {@code DELETE} statement and returns how many were removed
     * (T025: deleting a draft flash sale). {@code fk_sale_products_flash_sale} has no cascade, so the products must go
     * first. Bypasses the persistence context: callers must not keep using product entities of this flash sale loaded
     * in the same transaction. Callers hold the flash sale's row lock and have checked that it is a draft.
     */
    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM SaleProduct p WHERE p.flashSale.id = :flashSaleId")
    int deleteByFlashSaleId(@Param("flashSaleId") long flashSaleId);

    /**
     * All products of several flash sales in one query, grouped by flash sale and oldest first within each (T030 public
     * catalogue: one query per page, never one per flash sale); served by {@code idx_sale_products_flash_sale_id}.
     */
    List<SaleProduct> findByFlashSaleIdInOrderByFlashSaleIdAscIdAsc(Collection<Long> flashSaleIds);
}
