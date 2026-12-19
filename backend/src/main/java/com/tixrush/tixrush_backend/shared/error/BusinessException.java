package com.tixrush.tixrush_backend.shared.error;

import java.util.Objects;

import org.springframework.http.HttpStatus;

/**
 * An expected business failure that is reported to the client, for example "sold out" or "hold expired".
 *
 * <p>The HTTP status comes from the {@link ErrorCode}. The message becomes the ProblemDetail {@code detail} and is
 * shown to clients, so it must be a safe, user-facing sentence: never include SQL, internal identifiers of other
 * users, secrets or exception text. Use the subclasses for the common categories ({@link NotFoundException},
 * {@link ConflictException}); use this class directly for other codes (for example
 * {@code QUANTITY_LIMIT_EXCEEDED}).
 *
 * <p>Business exceptions are expected outcomes, so they carry no stack trace and are not logged as errors.
 */
public class BusinessException extends RuntimeException {

    private final ErrorCode errorCode;

    public BusinessException(ErrorCode errorCode, String clientMessage) {
        super(requireText(clientMessage), null, false, false);
        this.errorCode = Objects.requireNonNull(errorCode, "errorCode");
        if (errorCode.status().is5xxServerError()) {
            throw new IllegalArgumentException("Business exceptions describe client-visible outcomes; "
                    + errorCode + " is a server error");
        }
    }

    public ErrorCode errorCode() {
        return errorCode;
    }

    public HttpStatus status() {
        return errorCode.status();
    }

    private static String requireText(String clientMessage) {
        if (clientMessage == null || clientMessage.isBlank()) {
            throw new IllegalArgumentException("A business exception needs a client-facing message");
        }
        return clientMessage;
    }
}
