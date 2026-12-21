package com.tixrush.tixrush_backend.inventory.application;

import com.tixrush.tixrush_backend.inventory.domain.InventorySourceType;

/**
 * Command for {@link InventoryService#createPool}: the catalogue item a pool is provisioned for and its sellable
 * quantity (T026). Plain values only, so the caller (the catalog module's publish, T027/T028) needs none of the
 * inventory module's internals and the inventory module none of the catalog's entities (decision D-03). Validated by
 * the {@code InventoryPool} constructor.
 *
 * @param sourceType       {@code TICKET_CATEGORY} or {@code SALE_PRODUCT}
 * @param sourceId         the ticket category's or sale product's id (positive)
 * @param sellableQuantity the item's sellable quantity at publish time (positive)
 */
public record NewInventoryPool(InventorySourceType sourceType, long sourceId, int sellableQuantity) {
}
