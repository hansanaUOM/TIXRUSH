package com.tixrush.tixrush_backend.catalog.application;

import java.time.Instant;

/**
 * The organiser-editable details of a flash sale: the input of {@link OrganiserFlashSaleService#create} and
 * {@link OrganiserFlashSaleService#update} (T025). Like {@link EventDraft}, deliberately has no organiser id or status.
 * A flash sale has no venue or event start: its sale window is its schedule.
 *
 * @param description {@code null} when there is no description
 */
public record FlashSaleDraft(String title, String description, Instant saleStartsAt, Instant saleEndsAt) {
}
