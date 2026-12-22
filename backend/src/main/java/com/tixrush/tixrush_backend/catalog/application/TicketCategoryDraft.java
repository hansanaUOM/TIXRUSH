package com.tixrush.tixrush_backend.catalog.application;

import java.math.BigDecimal;

/**
 * The organiser-editable values of a ticket category: the input of {@link OrganiserTicketCategoryService#create} and
 * {@link OrganiserTicketCategoryService#update} (T023). The event comes from the URL and the caller's ownership, never
 * from this object.
 *
 * @param price in the platform currency ({@code tixrush.currency}); exact decimal, never floating point
 */
public record TicketCategoryDraft(String name, BigDecimal price, int sellableQuantity, int perUserLimit) {
}
