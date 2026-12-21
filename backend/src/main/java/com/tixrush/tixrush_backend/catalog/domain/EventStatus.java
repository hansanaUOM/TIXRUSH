package com.tixrush.tixrush_backend.catalog.domain;

/**
 * Lifecycle status of an {@link Event} (plan §4.4). Stored by constant name in {@code events.status}; the database
 * accepts exactly these names ({@code ck_events_status}), so renaming a constant needs a migration.
 *
 * <p>T021 only creates {@link #DRAFT} events. The transitions to {@link #PUBLISHED} and {@link #CANCELLED} are added
 * with their rules in T027.
 */
public enum EventStatus {

    /** Being prepared by its organiser; not visible to customers; categories and quantities editable. */
    DRAFT,

    /** Visible and sellable within its sale window; inventory pools exist. */
    PUBLISHED,

    /** Cancelled by its organiser; no new holds. */
    CANCELLED
}
