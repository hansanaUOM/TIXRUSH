package com.tixrush.tixrush_backend.catalog.api;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.tixrush.tixrush_backend.catalog.application.EventLifecycleService;
import com.tixrush.tixrush_backend.shared.security.CurrentUser;

/**
 * Publishing and cancelling an organiser's own event (T027). Same security as {@link OrganiserEventController}: only
 * {@code ROLE_ORGANISER} (URL rule on {@code /api/v1/organiser/**}), customers and admins {@code 403 ACCESS_DENIED}, a
 * missing/invalid token {@code 401 UNAUTHENTICATED}; the organiser is always {@link CurrentUser}. No request body.
 *
 * <ul>
 *   <li>{@code POST /api/v1/organiser/events/{id}/publish} → {@code 200} {@link OrganiserEventResponse} with
 *       {@code status: PUBLISHED}; one ACTIVE inventory pool per ticket category is created in the same transaction.
 *       {@code 404 NOT_FOUND} if missing or not the caller's; {@code 409 INVALID_STATE_TRANSITION} if not a draft;
 *       {@code 400 INVALID_SALE_CONFIGURATION} if it has no ticket category or its sale has already ended.</li>
 *   <li>{@code POST /api/v1/organiser/events/{id}/cancel} → {@code 200} with {@code status: CANCELLED}; a published
 *       event's pools are closed in the same transaction. {@code 404} as above; {@code 409 INVALID_STATE_TRANSITION}
 *       if already cancelled.</li>
 * </ul>
 */
@RestController
@RequestMapping(path = OrganiserEventController.EVENTS + "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
public class OrganiserEventLifecycleController {

    private final EventLifecycleService lifecycleService;

    public OrganiserEventLifecycleController(EventLifecycleService lifecycleService) {
        this.lifecycleService = lifecycleService;
    }

    @PostMapping("/publish")
    public OrganiserEventResponse publish(@PathVariable long id) {
        return OrganiserEventResponse.from(lifecycleService.publish(CurrentUser.id(), id));
    }

    @PostMapping("/cancel")
    public OrganiserEventResponse cancel(@PathVariable long id) {
        return OrganiserEventResponse.from(lifecycleService.cancel(CurrentUser.id(), id));
    }
}
