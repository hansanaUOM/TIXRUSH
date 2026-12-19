package com.tixrush.tixrush_backend.shared.api;

/**
 * One entry of the {@code errors} array in a {@code VALIDATION_FAILED} problem response.
 *
 * @param field   the request field, parameter or header name as the client sent it (nested fields use dots, e.g.
 *                {@code items[0].quantity})
 * @param message a safe, human-readable constraint message; the rejected value is never echoed
 */
public record FieldValidationError(String field, String message) {
}
