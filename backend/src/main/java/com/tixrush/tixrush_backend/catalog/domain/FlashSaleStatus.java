package com.tixrush.tixrush_backend.catalog.domain;

/**
 * Lifecycle status of a {@link FlashSale} (plan §4.4). Stored by constant name in {@code flash_sales.status}; the
 * database accepts exactly these names ({@code ck_flash_sales_status}), so renaming a constant needs a migration.
 *
 * <p>T024 only creates {@link #DRAFT} flash sales. The transitions to {@link #PUBLISHED} and {@link #CANCELLED} are
 * added with their rules in T028.
 */
public enum FlashSaleStatus {

    /** Being prepared by its organiser; not visible to customers; products and quantities editable. */
    DRAFT,

    /** Visible and sellable within its sale window; inventory pools exist. */
    PUBLISHED,

    /** Cancelled by its organiser; no new holds. */
    CANCELLED
}
