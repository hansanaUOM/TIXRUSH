package com.tixrush.tixrush_backend.catalog.api;

import java.time.Instant;

import com.tixrush.tixrush_backend.catalog.application.FlashSaleDetails;

/**
 * A flash sale as returned to its organiser by create, update and the paginated list (T025), shaped like
 * {@link OrganiserEventResponse}. Times are UTC ISO-8601 instants. There is no organiser field (the organiser is always
 * the caller) and no products (those are in {@link OrganiserFlashSaleDetailResponse}).
 *
 * @param description {@code null} when the flash sale has no description
 * @param status      {@code DRAFT}, {@code PUBLISHED} or {@code CANCELLED}
 */
public record OrganiserFlashSaleResponse(long id, String title, String description, Instant saleStartsAt,
        Instant saleEndsAt, String status, Instant createdAt, Instant updatedAt) {

    static OrganiserFlashSaleResponse from(FlashSaleDetails flashSale) {
        return new OrganiserFlashSaleResponse(flashSale.id(), flashSale.title(), flashSale.description(),
                flashSale.saleStartsAt(), flashSale.saleEndsAt(), flashSale.status().name(), flashSale.createdAt(),
                flashSale.updatedAt());
    }
}
