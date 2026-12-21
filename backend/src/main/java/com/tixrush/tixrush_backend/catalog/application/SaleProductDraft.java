package com.tixrush.tixrush_backend.catalog.application;

import java.math.BigDecimal;

/**
 * The organiser-editable values of a sale product: the input of {@link OrganiserSaleProductService#create} and
 * {@link OrganiserSaleProductService#update} (T025). The flash sale comes from the URL and the caller's ownership,
 * never from this object.
 *
 * @param description {@code null} when there is no description
 * @param price       in the platform currency ({@code tixrush.currency}); exact decimal, never floating point
 */
public record SaleProductDraft(String name, String description, BigDecimal price, int sellableQuantity,
        int perUserLimit) {
}
