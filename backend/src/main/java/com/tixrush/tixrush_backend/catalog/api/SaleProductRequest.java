package com.tixrush.tixrush_backend.catalog.api;

import java.math.BigDecimal;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import com.tixrush.tixrush_backend.catalog.application.SaleProductDraft;
import com.tixrush.tixrush_backend.catalog.domain.SaleProduct;

/**
 * Body of {@code POST /api/v1/organiser/flash-sales/{flashSaleId}/products} and {@code PUT .../products/{productId}}
 * (T025). PUT replaces all values, so both use the same shape and rules. Only these five properties exist; anything
 * else (a flash-sale or organiser id, an id) is not bound. Same rules as {@link TicketCategoryRequest}, plus an optional
 * description.
 *
 * <p>The limits are exactly the entity's ({@link SaleProduct}) and the {@code sale_products} columns':
 * <ul>
 *   <li>{@code name}: surrounding whitespace removed, then required and at most {@value SaleProduct#NAME_MAX_LENGTH}
 *       characters. <b>Not</b> unique within the flash sale (T024 decision): two products may share a name.</li>
 *   <li>{@code description}: optional; missing, empty or blank means none ({@code null}); at most
 *       {@value SaleProduct#DESCRIPTION_MAX_LENGTH} characters.</li>
 *   <li>{@code price}: a JSON number bound to {@link BigDecimal} (exact), at least 0, at most 10 integer digits and 2
 *       decimal places ({@code DECIMAL(12,2)}). More decimal places are rejected, never rounded ({@code 999.9},
 *       {@code 999.90} and {@code 999.900} are fine, {@code 999.995} is not).</li>
 *   <li>{@code sellableQuantity}, {@code perUserLimit}: whole numbers from 1 to {@value Integer#MAX_VALUE} (the
 *       {@code INT} columns), bound as {@code Long} so a too-large value is a field error. A fractional JSON number such
 *       as {@code 1.5} is malformed ({@code 400 INVALID_REQUEST}), never truncated
 *       ({@code spring.jackson.deserialization.accept-float-as-int=false}, T023).</li>
 * </ul>
 * Violations → {@code 400 VALIDATION_FAILED} naming the field. Wrong JSON types → {@code 400 INVALID_REQUEST}.
 */
public record SaleProductRequest(
        @NotBlank @Size(max = SaleProduct.NAME_MAX_LENGTH) String name,
        @Size(max = SaleProduct.DESCRIPTION_MAX_LENGTH) String description,
        @NotNull @DecimalMin(value = "0.00", message = "must not be negative")
        @Digits(integer = SaleProduct.PRICE_PRECISION - SaleProduct.PRICE_SCALE, fraction = SaleProduct.PRICE_SCALE,
                message = "must have at most 10 integer digits and 2 decimal places") BigDecimal price,
        @NotNull @Positive @Max(Integer.MAX_VALUE) Long sellableQuantity,
        @NotNull @Positive @Max(Integer.MAX_VALUE) Long perUserLimit) {

    public SaleProductRequest {
        name = name == null ? null : name.strip();
        description = description == null || description.isBlank() ? null : description;
        price = PriceInput.exactlyAtMoneyScale(price);
    }

    /** Only for a request that passed validation. */
    SaleProductDraft toDraft() {
        return new SaleProductDraft(name, description, price, Math.toIntExact(sellableQuantity),
                Math.toIntExact(perUserLimit));
    }
}
