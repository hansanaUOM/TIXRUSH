package com.tixrush.tixrush_backend.shared.error;

import org.springframework.http.HttpStatus;

/**
 * Machine-readable error codes returned in the {@code code} property of every API error (decision D-05).
 *
 * <p>The enum constant name is the public, stable value clients (the frontend, k6 scripts) switch on; never rename
 * one. Each code has exactly one HTTP status, defined here and nowhere else. The list mirrors
 * {@code IMPLEMENTATION_PLAN.md} §5.1; add new codes to both places. Codes for features that do not exist yet are
 * listed so that the contract is visible early; the owning task may refine a status with a plan update.
 */
public enum ErrorCode {

    // Request handling (T010)
    VALIDATION_FAILED(HttpStatus.BAD_REQUEST),
    INVALID_REQUEST(HttpStatus.BAD_REQUEST),
    NOT_FOUND(HttpStatus.NOT_FOUND),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED),
    UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR),

    // Authentication and authorisation (P2)
    UNAUTHENTICATED(HttpStatus.UNAUTHORIZED),
    ACCESS_DENIED(HttpStatus.FORBIDDEN),
    EMAIL_ALREADY_REGISTERED(HttpStatus.CONFLICT),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED),
    ACCOUNT_SUSPENDED(HttpStatus.FORBIDDEN),

    // Catalogue and sale lifecycle (P3)
    /** Well-formed but inconsistent sale data, e.g. a sale ending before it starts (400 since T022; was 422). */
    INVALID_SALE_CONFIGURATION(HttpStatus.BAD_REQUEST),
    INVALID_STATE_TRANSITION(HttpStatus.CONFLICT),
    /** Another ticket category of the same event already has this name, ignoring case (T023). */
    DUPLICATE_TICKET_CATEGORY_NAME(HttpStatus.CONFLICT),
    SALE_NOT_OPEN(HttpStatus.CONFLICT),
    SALE_ENDED(HttpStatus.CONFLICT),
    SALE_UNAVAILABLE(HttpStatus.CONFLICT),

    // Reservations (P4)
    SOLD_OUT(HttpStatus.CONFLICT),
    QUANTITY_LIMIT_EXCEEDED(HttpStatus.UNPROCESSABLE_CONTENT),
    IDEMPOTENCY_KEY_REQUIRED(HttpStatus.BAD_REQUEST),
    IDEMPOTENCY_CONFLICT(HttpStatus.CONFLICT),
    HOLD_EXPIRED(HttpStatus.CONFLICT),

    // Checkout and payments (P6)
    RESERVATION_NOT_PAYABLE(HttpStatus.CONFLICT),
    PAYMENT_FAILED(HttpStatus.PAYMENT_REQUIRED),

    // Waiting room and rate limiting (P7)
    QUEUE_TOKEN_REQUIRED(HttpStatus.FORBIDDEN),
    QUEUE_TOKEN_INVALID(HttpStatus.FORBIDDEN),
    RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS);

    private final HttpStatus status;

    ErrorCode(HttpStatus status) {
        this.status = status;
    }

    public HttpStatus status() {
        return status;
    }

    /**
     * Code for an error raised by Spring MVC itself (not by TixRush code), chosen from its HTTP status: 404, 405 and
     * 415 have their own codes, any other client error is {@link #INVALID_REQUEST}, any server error
     * {@link #INTERNAL_ERROR}.
     */
    public static ErrorCode forFrameworkStatus(int status) {
        return switch (status) {
            case 404 -> NOT_FOUND;
            case 405 -> METHOD_NOT_ALLOWED;
            case 415 -> UNSUPPORTED_MEDIA_TYPE;
            default -> status >= 500 ? INTERNAL_ERROR : INVALID_REQUEST;
        };
    }
}
