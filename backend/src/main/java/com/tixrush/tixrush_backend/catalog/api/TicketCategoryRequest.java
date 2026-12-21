package com.tixrush.tixrush_backend.catalog.api;

import java.math.BigDecimal;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import com.tixrush.tixrush_backend.catalog.application.TicketCategoryDraft;
import com.tixrush.tixrush_backend.catalog.domain.TicketCategory;

/**
 * Body of {@code POST /api/v1/organiser/events/{eventId}/ticket-categories} and
 * {@code PUT .../ticket-categories/{categoryId}} (T023). PUT replaces all values, so both use the same shape and rules.
 * Only these four properties exist; anything else (an event or organiser id, an id) is not bound.
 *
 * <p>The limits are exactly the entity's ({@link TicketCategory}) and the {@code ticket_categories} columns', so a
 * request that passes here never reaches a {@code TicketCategory} or database rule as invalid data:
 * <ul>
 *   <li>{@code name}: surrounding whitespace removed, then required and at most {@value TicketCategory#NAME_MAX_LENGTH}
 *       characters. Uniqueness within the event (ignoring case) is the database's job:
 *       {@code 409 DUPLICATE_TICKET_CATEGORY_NAME}.</li>
 *   <li>{@code price}: a JSON number bound to {@link BigDecimal} (exact; never floating point), at least 0, at most 10
 *       integer digits and 2 decimal places ({@code DECIMAL(12,2)}). More decimal places are rejected, never rounded
 *       ({@code 2500.5}, {@code 2500.50} and {@code 2500.500} are fine, {@code 2500.505} is not).</li>
 *   <li>{@code sellableQuantity}, {@code perUserLimit}: whole numbers from 1 to {@value Integer#MAX_VALUE} (the
 *       {@code INT} columns). Bound as {@code Long} so a too-large value is a field error rather than malformed JSON.
 *       A fractional JSON number such as {@code 1.5} is malformed ({@code 400 INVALID_REQUEST}), never truncated:
 *       {@code spring.jackson.deserialization.accept-float-as-int=false}.</li>
 * </ul>
 * Violations → {@code 400 VALIDATION_FAILED} naming the field. Wrong JSON types → {@code 400 INVALID_REQUEST}.
 */
public record TicketCategoryRequest(
        @NotBlank @Size(max = TicketCategory.NAME_MAX_LENGTH) String name,
        @NotNull @DecimalMin(value = "0.00", message = "must not be negative")
        @Digits(integer = TicketCategory.PRICE_PRECISION - TicketCategory.PRICE_SCALE,
                fraction = TicketCategory.PRICE_SCALE,
                message = "must have at most 10 integer digits and 2 decimal places") BigDecimal price,
        @NotNull @Positive @Max(Integer.MAX_VALUE) Long sellableQuantity,
        @NotNull @Positive @Max(Integer.MAX_VALUE) Long perUserLimit) {

    public TicketCategoryRequest {
        name = name == null ? null : name.strip();
        price = exactlyAtMoneyScale(price);
    }

    /**
     * {@code 10.500} → {@code 10.50} (equal value, as {@code TicketCategory} accepts it); a value that would need
     * rounding ({@code 10.505}) is returned unchanged so {@code @Digits} rejects it. Never rounds.
     */
    private static BigDecimal exactlyAtMoneyScale(BigDecimal price) {
        if (price == null || price.scale() <= TicketCategory.PRICE_SCALE) {
            return price;
        }
        try {
            return price.setScale(TicketCategory.PRICE_SCALE); // no rounding mode: throws if digits would be lost
        } catch (ArithmeticException needsRounding) {
            return price;
        }
    }

    /** Only for a request that passed validation. */
    TicketCategoryDraft toDraft() {
        return new TicketCategoryDraft(name, price, Math.toIntExact(sellableQuantity), Math.toIntExact(perUserLimit));
    }
}
