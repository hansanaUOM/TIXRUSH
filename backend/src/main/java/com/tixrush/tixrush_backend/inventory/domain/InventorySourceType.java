package com.tixrush.tixrush_backend.inventory.domain;

/**
 * The kind of catalogue item an {@link InventoryPool} holds stock for (T026). Together with the item's id it forms the
 * pool's polymorphic source identity {@code (source_type, source_id)}, unique per pool
 * ({@code uk_inventory_pools_source}). Stored by constant name in {@code inventory_pools.source_type}; the database
 * accepts exactly these names ({@code ck_inventory_pools_source_type}), so renaming a constant needs a migration.
 *
 * <p>A plain value type of the inventory module's public contract: the catalog module names its item with it when it
 * asks {@code InventoryService} for a pool (T027/T028), without either module depending on the other's entities.
 */
public enum InventorySourceType {

    /** A ticket category of an event; the source id is {@code ticket_categories.id}. */
    TICKET_CATEGORY,

    /** A product of a flash sale; the source id is {@code sale_products.id}. */
    SALE_PRODUCT
}
