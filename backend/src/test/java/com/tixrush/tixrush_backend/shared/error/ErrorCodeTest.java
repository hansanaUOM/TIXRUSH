package com.tixrush.tixrush_backend.shared.error;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class ErrorCodeTest {

    /**
     * Contract test: codes are part of the public API (plan §5.1). Renaming or removing one breaks clients, so this
     * list must only ever grow, together with §5.1.
     */
    @Test
    void publicCodesMatchThePlannedContract() {
        assertThat(Arrays.stream(ErrorCode.values()).map(Enum::name)).containsExactlyInAnyOrder(
                "VALIDATION_FAILED", "INVALID_REQUEST", "NOT_FOUND", "METHOD_NOT_ALLOWED", "UNSUPPORTED_MEDIA_TYPE",
                "INTERNAL_ERROR", "UNAUTHENTICATED", "ACCESS_DENIED", "EMAIL_ALREADY_REGISTERED", "INVALID_CREDENTIALS",
                "ACCOUNT_SUSPENDED", "INVALID_SALE_CONFIGURATION", "INVALID_STATE_TRANSITION",
                "DUPLICATE_TICKET_CATEGORY_NAME", "SALE_NOT_OPEN",
                "SALE_ENDED", "SALE_UNAVAILABLE", "SOLD_OUT", "QUANTITY_LIMIT_EXCEEDED", "IDEMPOTENCY_KEY_REQUIRED",
                "IDEMPOTENCY_CONFLICT", "HOLD_EXPIRED", "RESERVATION_NOT_PAYABLE", "PAYMENT_FAILED",
                "QUEUE_TOKEN_REQUIRED", "QUEUE_TOKEN_INVALID", "RATE_LIMITED");
    }

    @Test
    void everyCodeHasAnErrorStatus() {
        for (ErrorCode code : ErrorCode.values()) {
            assertThat(code.status().isError()).as(code.name()).isTrue();
        }
        assertThat(ErrorCode.INTERNAL_ERROR.status()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(ErrorCode.IDEMPOTENCY_CONFLICT.status()).isEqualTo(HttpStatus.CONFLICT); // fixed by D-15
    }

    @Test
    void frameworkStatusesMapToGenericCodes() {
        assertThat(ErrorCode.forFrameworkStatus(400)).isEqualTo(ErrorCode.INVALID_REQUEST);
        assertThat(ErrorCode.forFrameworkStatus(404)).isEqualTo(ErrorCode.NOT_FOUND);
        assertThat(ErrorCode.forFrameworkStatus(405)).isEqualTo(ErrorCode.METHOD_NOT_ALLOWED);
        assertThat(ErrorCode.forFrameworkStatus(406)).isEqualTo(ErrorCode.INVALID_REQUEST);
        assertThat(ErrorCode.forFrameworkStatus(415)).isEqualTo(ErrorCode.UNSUPPORTED_MEDIA_TYPE);
        assertThat(ErrorCode.forFrameworkStatus(500)).isEqualTo(ErrorCode.INTERNAL_ERROR);
        assertThat(ErrorCode.forFrameworkStatus(503)).isEqualTo(ErrorCode.INTERNAL_ERROR);
    }
}
