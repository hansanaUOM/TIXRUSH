package com.tixrush.tixrush_backend.catalog.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.tixrush.tixrush_backend.catalog.application.EventDraft;
import com.tixrush.tixrush_backend.catalog.domain.Event;

/**
 * Body of {@code POST /api/v1/organiser/events} and {@code PUT /api/v1/organiser/events/{id}} (T022). PUT replaces all
 * editable details, so both use the same shape and rules.
 *
 * <p>Only these six properties exist. Anything else in the JSON, such as {@code "organiserId"} or
 * {@code "status": "PUBLISHED"}, is not bound and has no effect: the organiser is the authenticated caller and the
 * status follows the event's lifecycle.
 *
 * <p>Normalisation before validation: surrounding whitespace is removed from {@code title} and {@code venue}; a missing,
 * empty or blank {@code description} means "no description" ({@code null}); otherwise the description is kept as sent.
 * The limits are the entity's ({@link Event}), so a request that passes here never breaks an entity length rule.
 *
 * <p>Times are {@link ApiTimestamp} strings: ISO-8601 with a zone offset, e.g. {@code 2027-01-10T10:00:00Z} or
 * {@code 2027-01-10T15:30:00+05:30} (converted to UTC). A value without offset, a number or a year outside the storable
 * range is a {@code 400 VALIDATION_FAILED} for that field. Precision beyond microseconds is truncated by the entity.
 * The schedule rules (sale end after sale start, event start after sale start) are business rules checked by
 * {@link Event}: {@code 400 INVALID_SALE_CONFIGURATION}.
 *
 * @param title         required, at most {@value Event#TITLE_MAX_LENGTH} characters
 * @param description   optional, at most {@value Event#DESCRIPTION_MAX_LENGTH} characters
 * @param venue         required, at most {@value Event#VENUE_MAX_LENGTH} characters
 * @param eventStartsAt required, when the event starts
 * @param saleStartsAt  required, when ticket sales open
 * @param saleEndsAt    required, when ticket sales close
 */
public record EventRequest(
        @NotBlank @Size(max = Event.TITLE_MAX_LENGTH) String title,
        @Size(max = Event.DESCRIPTION_MAX_LENGTH) String description,
        @NotBlank @Size(max = Event.VENUE_MAX_LENGTH) String venue,
        @NotNull @ApiTimestamp String eventStartsAt,
        @NotNull @ApiTimestamp String saleStartsAt,
        @NotNull @ApiTimestamp String saleEndsAt) {

    public EventRequest {
        title = title == null ? null : title.strip();
        description = description == null || description.isBlank() ? null : description;
        venue = venue == null ? null : venue.strip();
    }

    /** Only for a request that passed validation. */
    EventDraft toDraft() {
        return new EventDraft(title, description, venue, ApiTimestamp.Validator.parse(eventStartsAt),
                ApiTimestamp.Validator.parse(saleStartsAt), ApiTimestamp.Validator.parse(saleEndsAt));
    }
}
