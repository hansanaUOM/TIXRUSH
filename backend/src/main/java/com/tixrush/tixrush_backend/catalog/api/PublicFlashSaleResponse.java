package com.tixrush.tixrush_backend.catalog.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import com.tixrush.tixrush_backend.catalog.application.PublicFlashSaleView;

/**
 * A flash sale in the public catalogue (T030), the counterpart of {@link PublicEventResponse}. Times are UTC ISO-8601
 * instants. No organiser or record-keeping fields.
 *
 * @param description {@code null} when the flash sale has no description
 * @param status      persisted lifecycle status: {@code PUBLISHED} or {@code CANCELLED} (drafts are never public)
 * @param saleStatus  derived customer-facing status: {@code UPCOMING}, {@code ON_SALE}, {@code SOLD_OUT},
 *                    {@code ENDED} or {@code CANCELLED}
 * @param products    oldest first; {@code []} if none
 */
public record PublicFlashSaleResponse(long id, String title, String description, Instant saleStartsAt,
        Instant saleEndsAt, String status, String saleStatus, List<PublicSaleProductResponse> products) {

    /**
     * A sale product in the public catalogue.
     *
     * @param description       {@code null} when the product has no description
     * @param price             exact amount in the platform currency ({@code tixrush.currency}, LKR)
     * @param availableQuantity units a customer can still obtain: the product's inventory pool; {@code 0} if the sale
     *                          was cancelled
     */
    public record PublicSaleProductResponse(long id, String name, String description, BigDecimal price,
            int perUserLimit, int availableQuantity) {

        static PublicSaleProductResponse from(PublicFlashSaleView.Product product) {
            return new PublicSaleProductResponse(product.id(), product.name(), product.description(), product.price(),
                    product.perUserLimit(), product.availableQuantity());
        }
    }

    static PublicFlashSaleResponse from(PublicFlashSaleView flashSale) {
        return new PublicFlashSaleResponse(flashSale.id(), flashSale.title(), flashSale.description(),
                flashSale.saleStartsAt(), flashSale.saleEndsAt(), flashSale.status().name(),
                flashSale.saleStatus().name(),
                flashSale.products().stream().map(PublicSaleProductResponse::from).toList());
    }
}
