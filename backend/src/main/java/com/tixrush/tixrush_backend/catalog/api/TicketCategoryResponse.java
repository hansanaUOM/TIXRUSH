package com.tixrush.tixrush_backend.catalog.api;

import java.math.BigDecimal;

import com.tixrush.tixrush_backend.catalog.application.TicketCategoryDetails;

/**
 * A ticket category as returned to its organiser (T023).
 *
 * @param price exact JSON number with two decimal places (e.g. {@code 2500.00}) in the platform currency
 *              ({@code tixrush.currency}, LKR)
 */
public record TicketCategoryResponse(long id, String name, BigDecimal price, int sellableQuantity, int perUserLimit) {

    static TicketCategoryResponse from(TicketCategoryDetails category) {
        return new TicketCategoryResponse(category.id(), category.name(), category.price(),
                category.sellableQuantity(), category.perUserLimit());
    }
}
