package com.tixrush.tixrush_backend.catalog.infrastructure;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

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
}
