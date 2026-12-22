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

import com.tixrush.tixrush_backend.catalog.application.OrganiserSaleProductService;
import com.tixrush.tixrush_backend.shared.security.CurrentUser;

/**
 * Products of an organiser's draft flash sale (T025), shaped like {@link OrganiserTicketCategoryController}. Only
 * {@code ROLE_ORGANISER} reaches this controller (URL rule on {@code /api/v1/organiser/**}): customers and admins get
 * {@code 403}, a missing/invalid token {@code 401}. The organiser is always {@link CurrentUser}; ownership, the draft
 * rule and locking are in {@link OrganiserSaleProductService}. Products are read through the flash-sale detail
 * ({@code GET /api/v1/organiser/flash-sales/{id}}, field {@code products}), so a create has no {@code Location}.
 *
 * <ul>
 *   <li>{@code POST /api/v1/organiser/flash-sales/{flashSaleId}/products} with {@link SaleProductRequest} →
 *       {@code 201} {@link SaleProductResponse}.</li>
 *   <li>{@code PUT .../products/{productId}} with {@link SaleProductRequest} → {@code 200}.</li>
 *   <li>{@code DELETE .../products/{productId}} → {@code 204}, no body.</li>
 * </ul>
 *
 * Errors: {@code 400 VALIDATION_FAILED} (field errors), {@code 400 INVALID_REQUEST} (malformed JSON, wrong types,
 * fractional integers, non-numeric ids); {@code 404 NOT_FOUND} (flash sale not the caller's or missing; product not in
 * that flash sale); {@code 409 INVALID_STATE_TRANSITION} (flash sale not DRAFT). Names may repeat (no duplicate check).
 */
@RestController
@RequestMapping(path = OrganiserSaleProductController.PRODUCTS, produces = MediaType.APPLICATION_JSON_VALUE)
public class OrganiserSaleProductController {

    static final String PRODUCTS = "/api/v1/organiser/flash-sales/{flashSaleId}/products";

    private final OrganiserSaleProductService productService;

    public OrganiserSaleProductController(OrganiserSaleProductService productService) {
        this.productService = productService;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public SaleProductResponse create(@PathVariable long flashSaleId, @Valid @RequestBody SaleProductRequest request) {
        return SaleProductResponse.from(productService.create(CurrentUser.id(), flashSaleId, request.toDraft()));
    }

    @PutMapping(path = "/{productId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public SaleProductResponse update(@PathVariable long flashSaleId, @PathVariable long productId,
            @Valid @RequestBody SaleProductRequest request) {
        return SaleProductResponse.from(
                productService.update(CurrentUser.id(), flashSaleId, productId, request.toDraft()));
    }

    @DeleteMapping("/{productId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long flashSaleId, @PathVariable long productId) {
        productService.delete(CurrentUser.id(), flashSaleId, productId);
    }
}
