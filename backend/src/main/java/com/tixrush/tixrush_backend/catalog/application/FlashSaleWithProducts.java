package com.tixrush.tixrush_backend.catalog.application;

import java.util.List;

/**
 * An organiser's flash sale with its products (flash-sale detail, T025): the result of
 * {@link OrganiserFlashSaleService#get}. Loaded with two queries (the flash sale, then its products by flash-sale id),
 * never one query per product, as {@link EventWithTicketCategories}.
 *
 * @param products oldest first (ascending id); empty, never {@code null}, when the flash sale has none
 */
public record FlashSaleWithProducts(FlashSaleDetails flashSale, List<SaleProductDetails> products) {

    public FlashSaleWithProducts {
        products = List.copyOf(products);
    }
}
