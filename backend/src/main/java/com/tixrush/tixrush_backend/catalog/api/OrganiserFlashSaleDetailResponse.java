package com.tixrush.tixrush_backend.catalog.api;

import java.time.Instant;
import java.util.List;

import com.tixrush.tixrush_backend.catalog.application.FlashSaleDetails;
import com.tixrush.tixrush_backend.catalog.application.FlashSaleWithProducts;

/**
 * Response of {@code GET /api/v1/organiser/flash-sales/{id}} (flash-sale detail, T025): the fields of
 * {@link OrganiserFlashSaleResponse} plus the flash sale's products, as {@link OrganiserEventDetailResponse} does for
 * events. The list, create and update endpoints return {@link OrganiserFlashSaleResponse}, so a paginated list never
 * loads products.
 *
 * @param products oldest first (ascending id); {@code []} when the flash sale has none
 */
public record OrganiserFlashSaleDetailResponse(long id, String title, String description, Instant saleStartsAt,
        Instant saleEndsAt, String status, Instant createdAt, Instant updatedAt, List<SaleProductResponse> products) {

    static OrganiserFlashSaleDetailResponse from(FlashSaleWithProducts detail) {
        FlashSaleDetails flashSale = detail.flashSale();
        return new OrganiserFlashSaleDetailResponse(flashSale.id(), flashSale.title(), flashSale.description(),
                flashSale.saleStartsAt(), flashSale.saleEndsAt(), flashSale.status().name(), flashSale.createdAt(),
                flashSale.updatedAt(), detail.products().stream().map(SaleProductResponse::from).toList());
    }
}
