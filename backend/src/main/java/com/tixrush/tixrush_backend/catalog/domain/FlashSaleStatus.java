package com.tixrush.tixrush_backend.catalog.domain;

/**
 * Lifecycle status of a {@link FlashSale} (plan §4.4). Stored by constant name in {@code flash_sales.status}; the
 * database accepts exactly these names ({@code ck_flash_sales_status}), so renaming a constant needs a migration.
 *
 * <p>New flash sales are {@link #DRAFT} (T024). T028 added the transitions DRAFT → {@link #PUBLISHED} (inventory pools
 * created) and DRAFT/PUBLISHED → {@link #CANCELLED} (pools closed); CANCELLED is final.
 */
public enum FlashSaleStatus {

    /** Being prepared by its organiser; not visible to customers; products and quantities editable. */
    DRAFT,

    /** Visible and sellable within its sale window; inventory pools exist. */
    PUBLISHED,

    /** Cancelled by its organiser; its pools are CLOSED, so no new holds (Q-07: sold units are not refunded). */
    CANCELLED
}
