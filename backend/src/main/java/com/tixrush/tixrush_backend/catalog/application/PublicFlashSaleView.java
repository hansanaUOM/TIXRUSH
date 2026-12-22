package com.tixrush.tixrush_backend.catalog.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import com.tixrush.tixrush_backend.catalog.domain.FlashSaleStatus;
import com.tixrush.tixrush_backend.catalog.domain.SaleStatus;

/**
 * A flash sale as shown in the public catalogue (T030), the counterpart of {@link PublicEventView}: only
 * customer-relevant fields (no organiser, no timestamps of record keeping), the persisted lifecycle {@code status}
 * (PUBLISHED or CANCELLED) and the derived {@code saleStatus}. The result of {@link PublicFlashSaleCatalogueService};
 * entities never leave the application layer (decision D-04).
 */
public record PublicFlashSaleView(long id, String title, String description, Instant saleStartsAt, Instant saleEndsAt,
        FlashSaleStatus status, SaleStatus saleStatus, List<Product> products) {

    public PublicFlashSaleView {
        products = List.copyOf(products);
    }

    /**
     * A sale product with the stock a customer can still obtain.
     *
     * @param description       {@code null} when the product has no description
     * @param availableQuantity the {@code available_quantity} of the product's ACTIVE {@code SALE_PRODUCT} pool;
     *                          {@code 0} when the pool is CLOSED (cancelled sale) or, inconsistently, missing — never
     *                          the configured sellable quantity
     */
    public record Product(long id, String name, String description, BigDecimal price, int perUserLimit,
            int availableQuantity) {
    }

    /** One page of published flash sales and the time ({@code serverTime}) the statuses were derived at. */
    public record PageResult(org.springframework.data.domain.Page<PublicFlashSaleView> flashSales,
            Instant serverTime) {
    }

    /** One flash sale and the time ({@code serverTime}) its status was derived at. */
    public record Detail(PublicFlashSaleView flashSale, Instant serverTime) {
    }
}
