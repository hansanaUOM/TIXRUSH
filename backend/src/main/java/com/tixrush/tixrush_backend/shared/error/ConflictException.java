package com.tixrush.tixrush_backend.shared.error;

import org.springframework.http.HttpStatus;

/**
 * The request is valid but conflicts with the current state of a resource (409), for example {@code SOLD_OUT},
 * {@code HOLD_EXPIRED} or {@code IDEMPOTENCY_CONFLICT}. Only codes whose status is 409 are accepted, so the category
 * and the HTTP status cannot disagree.
 */
public class ConflictException extends BusinessException {

    public ConflictException(ErrorCode errorCode, String clientMessage) {
        super(requireConflict(errorCode), clientMessage);
    }

    private static ErrorCode requireConflict(ErrorCode errorCode) {
        if (errorCode == null || errorCode.status() != HttpStatus.CONFLICT) {
            throw new IllegalArgumentException(errorCode + " is not a 409 Conflict error code");
        }
        return errorCode;
    }
}
