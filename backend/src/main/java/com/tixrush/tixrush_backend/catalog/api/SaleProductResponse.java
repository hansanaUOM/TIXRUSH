package com.tixrush.tixrush_backend.catalog.api;

import java.math.BigDecimal;

import com.tixrush.tixrush_backend.catalog.application.SaleProductDetails;

/**
 * A sale product as returned to its organiser (T025); {@link TicketCategoryResponse} plus the description.
 *
 * @param description {@code null} when the product has no description
 * @param price       exact JSON number with two decimal places (e.g. {@code 999.99}) in the platform currency
 *                    ({@code tixrush.currency}, LKR)
 */
public record SaleProductResponse(long id, String name, String description, BigDecimal price, int sellableQuantity,
        int perUserLimit) {

    static SaleProductResponse from(SaleProductDetails product) {
        return new SaleProductResponse(product.id(), product.name(), product.description(), product.price(),
                product.sellableQuantity(), product.perUserLimit());
    }
}
