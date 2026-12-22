package com.tixrush.tixrush_backend.catalog.api;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.tixrush.tixrush_backend.catalog.application.FlashSaleLifecycleService;
import com.tixrush.tixrush_backend.shared.security.CurrentUser;

/**
 * Publishing and cancelling an organiser's own flash sale (T028), like {@link OrganiserEventLifecycleController}. Only
 * {@code ROLE_ORGANISER} (URL rule on {@code /api/v1/organiser/**}): customers and admins {@code 403 ACCESS_DENIED}, a
 * missing/invalid token {@code 401 UNAUTHENTICATED}; the organiser is always {@link CurrentUser}. No request body.
 *
 * <ul>
 *   <li>{@code POST /api/v1/organiser/flash-sales/{id}/publish} → {@code 200} {@link OrganiserFlashSaleResponse} with
 *       {@code status: PUBLISHED}; one ACTIVE {@code SALE_PRODUCT} inventory pool per product is created in the same
 *       transaction. {@code 404 NOT_FOUND} if missing or not the caller's; {@code 409 INVALID_STATE_TRANSITION} if not
 *       a draft; {@code 400 INVALID_SALE_CONFIGURATION} if it has no product or its sale has already ended.</li>
 *   <li>{@code POST /api/v1/organiser/flash-sales/{id}/cancel} → {@code 200} with {@code status: CANCELLED}; a
 *       published flash sale's pools are closed in the same transaction. {@code 404} as above;
 *       {@code 409 INVALID_STATE_TRANSITION} if already cancelled.</li>
 * </ul>
 */
@RestController
@RequestMapping(path = OrganiserFlashSaleController.FLASH_SALES + "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
public class OrganiserFlashSaleLifecycleController {

    private final FlashSaleLifecycleService lifecycleService;

    public OrganiserFlashSaleLifecycleController(FlashSaleLifecycleService lifecycleService) {
        this.lifecycleService = lifecycleService;
    }

    @PostMapping("/publish")
    public OrganiserFlashSaleResponse publish(@PathVariable long id) {
        return OrganiserFlashSaleResponse.from(lifecycleService.publish(CurrentUser.id(), id));
    }

    @PostMapping("/cancel")
    public OrganiserFlashSaleResponse cancel(@PathVariable long id) {
        return OrganiserFlashSaleResponse.from(lifecycleService.cancel(CurrentUser.id(), id));
    }
}
