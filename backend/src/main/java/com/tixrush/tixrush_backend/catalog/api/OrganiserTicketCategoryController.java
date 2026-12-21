package com.tixrush.tixrush_backend.catalog.api;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.tixrush.tixrush_backend.catalog.application.OrganiserTicketCategoryService;
import com.tixrush.tixrush_backend.shared.security.CurrentUser;

/**
 * Ticket categories of an organiser's draft event (T023). Only {@code ROLE_ORGANISER} reaches this controller (URL
 * rule on {@code /api/v1/organiser/**}): customers and admins get {@code 403}, a missing/invalid token {@code 401}. The
 * organiser is always {@link CurrentUser}; ownership, the draft rule and locking are in
 * {@link OrganiserTicketCategoryService}. Categories are read through the event detail
 * ({@code GET /api/v1/organiser/events/{id}}, field {@code ticketCategories}).
 *
 * <ul>
 *   <li>{@code POST /api/v1/organiser/events/{eventId}/ticket-categories} with {@link TicketCategoryRequest} →
 *       {@code 201} {@link TicketCategoryResponse}.</li>
 *   <li>{@code PUT .../ticket-categories/{categoryId}} with {@link TicketCategoryRequest} → {@code 200}.</li>
 *   <li>{@code DELETE .../ticket-categories/{categoryId}} → {@code 204}, no body.</li>
 * </ul>
 *
 * Errors: {@code 400 VALIDATION_FAILED} (field errors), {@code 400 INVALID_REQUEST} (malformed JSON, wrong types,
 * non-numeric ids); {@code 404 NOT_FOUND} (event not the caller's or missing; category not in that event);
 * {@code 409 INVALID_STATE_TRANSITION} (event not DRAFT); {@code 409 DUPLICATE_TICKET_CATEGORY_NAME}.
 */
@RestController
@RequestMapping(path = OrganiserTicketCategoryController.CATEGORIES, produces = MediaType.APPLICATION_JSON_VALUE)
public class OrganiserTicketCategoryController {

    static final String CATEGORIES = "/api/v1/organiser/events/{eventId}/ticket-categories";

    private final OrganiserTicketCategoryService categoryService;

    public OrganiserTicketCategoryController(OrganiserTicketCategoryService categoryService) {
        this.categoryService = categoryService;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public TicketCategoryResponse create(@PathVariable long eventId,
            @Valid @RequestBody TicketCategoryRequest request) {
        return TicketCategoryResponse.from(categoryService.create(CurrentUser.id(), eventId, request.toDraft()));
    }

    @PutMapping(path = "/{categoryId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public TicketCategoryResponse update(@PathVariable long eventId, @PathVariable long categoryId,
            @Valid @RequestBody TicketCategoryRequest request) {
        return TicketCategoryResponse.from(
                categoryService.update(CurrentUser.id(), eventId, categoryId, request.toDraft()));
    }

    @DeleteMapping("/{categoryId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long eventId, @PathVariable long categoryId) {
        categoryService.delete(CurrentUser.id(), eventId, categoryId);
    }
}
