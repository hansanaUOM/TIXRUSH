package com.tixrush.tixrush_backend.catalog.application;

import java.time.Instant;

import com.tixrush.tixrush_backend.catalog.domain.Event;
import com.tixrush.tixrush_backend.catalog.domain.EventStatus;

/**
 * An event as seen by its organiser (T022): the result of {@link OrganiserEventService}. The {@link Event} entity
 * itself never leaves the application layer (decision D-04).
 */
public record EventDetails(long id, String title, String description, String venue, Instant eventStartsAt,
        Instant saleStartsAt, Instant saleEndsAt, EventStatus status, Instant createdAt, Instant updatedAt) {

    static EventDetails from(Event event) {
        return new EventDetails(event.getId(), event.getTitle(), event.getDescription(), event.getVenue(),
                event.getEventStartsAt(), event.getSaleStartsAt(), event.getSaleEndsAt(), event.getStatus(),
                event.getCreatedAt(), event.getUpdatedAt());
    }
}
