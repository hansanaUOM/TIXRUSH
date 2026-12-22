package com.tixrush.tixrush_backend.catalog.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.tixrush.tixrush_backend.catalog.application.FlashSaleDraft;
import com.tixrush.tixrush_backend.catalog.domain.FlashSale;

/**
 * Body of {@code POST /api/v1/organiser/flash-sales} and {@code PUT /api/v1/organiser/flash-sales/{id}} (T025). PUT
 * replaces all editable details, so both use the same shape and rules. Same conventions as {@link EventRequest}, without
 * venue and event start (a flash sale has neither).
 *
 * <p>Only these four properties exist. Anything else in the JSON, such as {@code "organiserId"} or
 * {@code "status": "PUBLISHED"}, is not bound and has no effect.
 *
 * <p>Normalisation before validation: surrounding whitespace is removed from {@code title}; a missing, empty or blank
 * {@code description} means "no description" ({@code null}); otherwise the description is kept as sent. The limits are
 * the entity's ({@link FlashSale}) and the {@code flash_sales} columns'.
 *
 * <p>Times are {@link ApiTimestamp} strings (ISO-8601 with a zone offset, converted to UTC); anything else is a
 * {@code 400 VALIDATION_FAILED} for that field. The sale window (end strictly after start) is the business rule shared
 * with events ({@code CatalogRules}), checked by {@link FlashSale}: {@code 400 INVALID_SALE_CONFIGURATION}.
 *
 * @param title        required, at most {@value FlashSale#TITLE_MAX_LENGTH} characters
 * @param description  optional, at most {@value FlashSale#DESCRIPTION_MAX_LENGTH} characters
 * @param saleStartsAt required, when the sale opens
 * @param saleEndsAt   required, when the sale closes
 */
public record FlashSaleRequest(
        @NotBlank @Size(max = FlashSale.TITLE_MAX_LENGTH) String title,
        @Size(max = FlashSale.DESCRIPTION_MAX_LENGTH) String description,
        @NotNull @ApiTimestamp String saleStartsAt,
        @NotNull @ApiTimestamp String saleEndsAt) {

    public FlashSaleRequest {
        title = title == null ? null : title.strip();
        description = description == null || description.isBlank() ? null : description;
    }

    /** Only for a request that passed validation. */
    FlashSaleDraft toDraft() {
        return new FlashSaleDraft(title, description, ApiTimestamp.Validator.parse(saleStartsAt),
                ApiTimestamp.Validator.parse(saleEndsAt));
    }
}
