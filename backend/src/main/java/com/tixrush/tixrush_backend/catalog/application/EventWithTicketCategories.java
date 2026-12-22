package com.tixrush.tixrush_backend.catalog.application;

import java.util.List;

/**
 * An organiser's event with its ticket categories (event detail, T023): the result of
 * {@link OrganiserEventService#get}. Loaded with two queries (the event, then its categories by event id), never one
 * query per category.
 *
 * @param ticketCategories oldest first (ascending id); empty, never {@code null}, when the event has none
 */
public record EventWithTicketCategories(EventDetails event, List<TicketCategoryDetails> ticketCategories) {

    public EventWithTicketCategories {
        ticketCategories = List.copyOf(ticketCategories);
    }
}
