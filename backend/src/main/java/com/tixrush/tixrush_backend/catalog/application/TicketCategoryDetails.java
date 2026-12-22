package com.tixrush.tixrush_backend.catalog.application;

import java.math.BigDecimal;

import com.tixrush.tixrush_backend.catalog.domain.TicketCategory;

/**
 * A ticket category as seen by its organiser (T023). The {@link TicketCategory} entity never leaves the application
 * layer (decision D-04).
 *
 * @param price always scale 2, e.g. {@code 2500.00}
 */
public record TicketCategoryDetails(long id, String name, BigDecimal price, int sellableQuantity, int perUserLimit) {

    static TicketCategoryDetails from(TicketCategory category) {
        return new TicketCategoryDetails(category.getId(), category.getName(), category.getPrice(),
                category.getSellableQuantity(), category.getPerUserLimit());
    }
}
