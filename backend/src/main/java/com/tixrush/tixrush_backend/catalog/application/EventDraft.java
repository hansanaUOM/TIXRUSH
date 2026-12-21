package com.tixrush.tixrush_backend.catalog.application;

import java.time.Instant;

/**
 * The organiser-editable details of an event: the input of {@link OrganiserEventService#create} and
 * {@link OrganiserEventService#update} (T022). Deliberately has no organiser id or status: the organiser comes from
 * the authenticated caller and the status from the event's lifecycle, never from client input.
 *
 * @param description {@code null} when there is no description
 */
public record EventDraft(String title, String description, String venue, Instant eventStartsAt,
        Instant saleStartsAt, Instant saleEndsAt) {
}
