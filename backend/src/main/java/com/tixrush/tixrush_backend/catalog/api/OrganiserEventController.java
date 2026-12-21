package com.tixrush.tixrush_backend.catalog.api;

import java.net.URI;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.tixrush.tixrush_backend.catalog.application.OrganiserEventService;
import com.tixrush.tixrush_backend.shared.api.PageResponse;
import com.tixrush.tixrush_backend.shared.security.CurrentUser;

/**
 * Organiser event drafts (T022). Only {@code ROLE_ORGANISER} reaches this controller (URL rule on
 * {@code /api/v1/organiser/**}, T017): customers and admins get {@code 403 ACCESS_DENIED}, a missing/invalid token
 * {@code 401 UNAUTHENTICATED}. The organiser is always {@link CurrentUser}; the rules live in
 * {@link OrganiserEventService} and the {@code Event} entity.
 *
 * <ul>
 *   <li>{@code POST /api/v1/organiser/events} with {@link EventRequest} → {@code 201} {@link OrganiserEventResponse}
 *       ({@code status: DRAFT}) and {@code Location: /api/v1/organiser/events/{id}}.</li>
 *   <li>{@code GET /api/v1/organiser/events?page&size} → {@code 200} {@link PageResponse} of the caller's own events,
 *       oldest first; {@code page} ≥ 0 (default 0), {@code size} 1–{@value PageResponse#MAX_SIZE} (default
 *       {@value PageResponse#DEFAULT_SIZE}).</li>
 *   <li>{@code GET /api/v1/organiser/events/{id}} → {@code 200} {@link OrganiserEventDetailResponse} (with
 *       {@code ticketCategories}, T023); {@code 404 NOT_FOUND} if missing or not the caller's.</li>
 *   <li>{@code PUT /api/v1/organiser/events/{id}} with {@link EventRequest} → {@code 200} with the updated event;
 *       {@code 404 NOT_FOUND} as above; {@code 409 INVALID_STATE_TRANSITION} if the event is not a draft.</li>
 * </ul>
 *
 * Errors: {@code 400 VALIDATION_FAILED} with {@code errors[]} (missing/blank/too long fields, a time that is not an
 * {@link ApiTimestamp}, page/size out of range); {@code 400 INVALID_SALE_CONFIGURATION} (schedule);
 * {@code 400 INVALID_REQUEST} (malformed JSON, a non-numeric id/page/size); {@code 415} for a non-JSON body.
 */
@RestController
@RequestMapping(path = OrganiserEventController.EVENTS, produces = MediaType.APPLICATION_JSON_VALUE)
public class OrganiserEventController {

    static final String EVENTS = "/api/v1/organiser/events";

    private final OrganiserEventService eventService;

    public OrganiserEventController(OrganiserEventService eventService) {
        this.eventService = eventService;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<OrganiserEventResponse> create(@Valid @RequestBody EventRequest request) {
        OrganiserEventResponse created = OrganiserEventResponse.from(
                eventService.create(CurrentUser.id(), request.toDraft()));
        return ResponseEntity.created(URI.create(EVENTS + "/" + created.id())).body(created);
    }

    @GetMapping
    public PageResponse<OrganiserEventResponse> list(
            @RequestParam(name = "page", defaultValue = "0") @Min(0) int page,
            @RequestParam(name = "size", defaultValue = "" + PageResponse.DEFAULT_SIZE)
            @Min(1) @Max(PageResponse.MAX_SIZE) int size) {
        return PageResponse.from(eventService.list(CurrentUser.id(), page, size), OrganiserEventResponse::from);
    }

    @GetMapping("/{id}")
    public OrganiserEventDetailResponse get(@PathVariable long id) {
        return OrganiserEventDetailResponse.from(eventService.get(CurrentUser.id(), id));
    }

    @PutMapping(path = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public OrganiserEventResponse update(@PathVariable long id, @Valid @RequestBody EventRequest request) {
        return OrganiserEventResponse.from(eventService.update(CurrentUser.id(), id, request.toDraft()));
    }
}
