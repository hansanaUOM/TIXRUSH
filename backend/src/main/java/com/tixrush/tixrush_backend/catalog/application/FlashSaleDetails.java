package com.tixrush.tixrush_backend.catalog.application;

import java.time.Instant;

import com.tixrush.tixrush_backend.catalog.domain.FlashSale;
import com.tixrush.tixrush_backend.catalog.domain.FlashSaleStatus;

/**
 * A flash sale as seen by its organiser (T025): the result of {@link OrganiserFlashSaleService}. The {@link FlashSale}
 * entity itself never leaves the application layer (decision D-04).
 */
public record FlashSaleDetails(long id, String title, String description, Instant saleStartsAt, Instant saleEndsAt,
        FlashSaleStatus status, Instant createdAt, Instant updatedAt) {

    static FlashSaleDetails from(FlashSale flashSale) {
        return new FlashSaleDetails(flashSale.getId(), flashSale.getTitle(), flashSale.getDescription(),
                flashSale.getSaleStartsAt(), flashSale.getSaleEndsAt(), flashSale.getStatus(),
                flashSale.getCreatedAt(), flashSale.getUpdatedAt());
    }
}
