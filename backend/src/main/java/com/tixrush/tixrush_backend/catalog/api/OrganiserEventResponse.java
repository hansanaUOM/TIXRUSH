package com.tixrush.tixrush_backend.catalog.api;

import java.time.Instant;

import com.tixrush.tixrush_backend.catalog.application.EventDetails;

/**
 * An event as returned to its organiser (T022). Times are UTC ISO-8601 instants (e.g. {@code 2027-01-10T10:00:00Z}).
 * There is no organiser field: the organiser is always the caller. Ticket categories are added to the event view by
 * T023.
 *
 * @param description {@code null} when the event has no description
 * @param status      {@code DRAFT}, {@code PUBLISHED} or {@code CANCELLED}
 */
public record OrganiserEventResponse(long id, String title, String description, String venue, Instant eventStartsAt,
        Instant saleStartsAt, Instant saleEndsAt, String status, Instant createdAt, Instant updatedAt) {

    static OrganiserEventResponse from(EventDetails event) {
        return new OrganiserEventResponse(event.id(), event.title(), event.description(), event.venue(),
                event.eventStartsAt(), event.saleStartsAt(), event.saleEndsAt(), event.status().name(),
                event.createdAt(), event.updatedAt());
    }
}
