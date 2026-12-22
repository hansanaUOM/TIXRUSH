package com.tixrush.tixrush_backend.catalog.application;

import java.math.BigDecimal;

import com.tixrush.tixrush_backend.catalog.domain.SaleProduct;

/**
 * A sale product as seen by its organiser (T025). The {@link SaleProduct} entity never leaves the application layer
 * (decision D-04).
 *
 * @param description {@code null} when the product has no description
 * @param price       always scale 2, e.g. {@code 999.99}
 */
public record SaleProductDetails(long id, String name, String description, BigDecimal price, int sellableQuantity,
        int perUserLimit) {

    static SaleProductDetails from(SaleProduct product) {
        return new SaleProductDetails(product.getId(), product.getName(), product.getDescription(), product.getPrice(),
                product.getSellableQuantity(), product.getPerUserLimit());
    }
}
