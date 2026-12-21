package com.tixrush.tixrush_backend.catalog.api;

import java.net.URI;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.tixrush.tixrush_backend.catalog.application.OrganiserFlashSaleService;
import com.tixrush.tixrush_backend.shared.api.PageResponse;
import com.tixrush.tixrush_backend.shared.security.CurrentUser;

/**
 * Organiser flash-sale drafts (T025), shaped like {@link OrganiserEventController}. Only {@code ROLE_ORGANISER} reaches
 * this controller (URL rule on {@code /api/v1/organiser/**}): customers and admins get {@code 403 ACCESS_DENIED}, a
 * missing/invalid token {@code 401 UNAUTHENTICATED}. The organiser is always {@link CurrentUser}; the rules live in
 * {@link OrganiserFlashSaleService} and the {@code FlashSale} entity.
 *
 * <ul>
 *   <li>{@code POST /api/v1/organiser/flash-sales} with {@link FlashSaleRequest} → {@code 201}
 *       {@link OrganiserFlashSaleResponse} ({@code status: DRAFT}) and
 *       {@code Location: /api/v1/organiser/flash-sales/{id}}.</li>
 *   <li>{@code GET /api/v1/organiser/flash-sales?page&size} → {@code 200} {@link PageResponse} of the caller's own
 *       flash sales, oldest first; {@code page} ≥ 0 (default 0), {@code size} 1–{@value PageResponse#MAX_SIZE}
 *       (default {@value PageResponse#DEFAULT_SIZE}).</li>
 *   <li>{@code GET /api/v1/organiser/flash-sales/{id}} → {@code 200} {@link OrganiserFlashSaleDetailResponse} (with
 *       {@code products}); {@code 404 NOT_FOUND} if missing or not the caller's.</li>
 *   <li>{@code PUT /api/v1/organiser/flash-sales/{id}} with {@link FlashSaleRequest} → {@code 200} with the updated
 *       flash sale; {@code 404} as above; {@code 409 INVALID_STATE_TRANSITION} if it is not a draft.</li>
 *   <li>{@code DELETE /api/v1/organiser/flash-sales/{id}} → {@code 204}, no body (the flash sale and its products);
 *       {@code 404} as above; {@code 409 INVALID_STATE_TRANSITION} if it is not a draft.</li>
 * </ul>
 *
 * Errors: {@code 400 VALIDATION_FAILED} with {@code errors[]} (missing/blank/too long fields, a time that is not an
 * {@link ApiTimestamp}, page/size out of range); {@code 400 INVALID_SALE_CONFIGURATION} (sale window);
 * {@code 400 INVALID_REQUEST} (malformed JSON, a non-numeric id/page/size); {@code 415} for a non-JSON body. Products:
 * {@link OrganiserSaleProductController}.
 */
@RestController
@RequestMapping(path = OrganiserFlashSaleController.FLASH_SALES, produces = MediaType.APPLICATION_JSON_VALUE)
public class OrganiserFlashSaleController {

    static final String FLASH_SALES = "/api/v1/organiser/flash-sales";

    private final OrganiserFlashSaleService flashSaleService;

    public OrganiserFlashSaleController(OrganiserFlashSaleService flashSaleService) {
        this.flashSaleService = flashSaleService;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<OrganiserFlashSaleResponse> create(@Valid @RequestBody FlashSaleRequest request) {
        OrganiserFlashSaleResponse created = OrganiserFlashSaleResponse.from(
                flashSaleService.create(CurrentUser.id(), request.toDraft()));
        return ResponseEntity.created(URI.create(FLASH_SALES + "/" + created.id())).body(created);
    }

    @GetMapping
    public PageResponse<OrganiserFlashSaleResponse> list(
            @RequestParam(name = "page", defaultValue = "0") @Min(0) int page,
            @RequestParam(name = "size", defaultValue = "" + PageResponse.DEFAULT_SIZE)
            @Min(1) @Max(PageResponse.MAX_SIZE) int size) {
        return PageResponse.from(flashSaleService.list(CurrentUser.id(), page, size), OrganiserFlashSaleResponse::from);
    }

    @GetMapping("/{id}")
    public OrganiserFlashSaleDetailResponse get(@PathVariable long id) {
        return OrganiserFlashSaleDetailResponse.from(flashSaleService.get(CurrentUser.id(), id));
    }

    @PutMapping(path = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public OrganiserFlashSaleResponse update(@PathVariable long id, @Valid @RequestBody FlashSaleRequest request) {
        return OrganiserFlashSaleResponse.from(flashSaleService.update(CurrentUser.id(), id, request.toDraft()));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long id) {
        flashSaleService.delete(CurrentUser.id(), id);
    }
}
