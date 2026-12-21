package com.tixrush.tixrush_backend.catalog.domain;

/**
 * Lifecycle status of an {@link Event} (plan §4.4). Stored by constant name in {@code events.status}; the database
 * accepts exactly these names ({@code ck_events_status}), so renaming a constant needs a migration.
 *
 * <p>New events are {@link #DRAFT} (T021). T027 added the transitions DRAFT → {@link #PUBLISHED} (inventory pools
 * created) and DRAFT/PUBLISHED → {@link #CANCELLED} (pools closed); CANCELLED is final.
 */
public enum EventStatus {

    /** Being prepared by its organiser; not visible to customers; categories and quantities editable. */
    DRAFT,

    /** Visible and sellable within its sale window; inventory pools exist. */
    PUBLISHED,

    /** Cancelled by its organiser; its pools are CLOSED, so no new holds (Q-07: sold tickets are not refunded). */
    CANCELLED
}
