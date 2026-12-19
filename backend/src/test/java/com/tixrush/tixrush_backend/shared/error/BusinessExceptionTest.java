package com.tixrush.tixrush_backend.shared.error;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class BusinessExceptionTest {

    @Test
    void notFoundUsesNotFoundCodeAndStatus() {
        NotFoundException ex = new NotFoundException("Event was not found.");

        assertThat(ex.errorCode()).isEqualTo(ErrorCode.NOT_FOUND);
        assertThat(ex.status()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(ex.getMessage()).isEqualTo("Event was not found.");
    }

    @Test
    void conflictTakesStatusFromItsCode() {
        ConflictException ex = new ConflictException(ErrorCode.SOLD_OUT, "Sold out.");

        assertThat(ex.errorCode()).isEqualTo(ErrorCode.SOLD_OUT);
        assertThat(ex.status()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void conflictRejectsCodesThatAreNotConflicts() {
        assertThatThrownBy(() -> new ConflictException(ErrorCode.NOT_FOUND, "x"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ConflictException(null, "x")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void otherBusinessCodesKeepTheirOwnStatus() {
        BusinessException ex = new BusinessException(ErrorCode.QUANTITY_LIMIT_EXCEEDED, "Too many tickets.");

        assertThat(ex.status()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
    }

    @Test
    void rejectsServerErrorCodesAndBlankMessages() {
        assertThatThrownBy(() -> new BusinessException(ErrorCode.INTERNAL_ERROR, "x"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BusinessException(ErrorCode.SOLD_OUT, " "))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BusinessException(null, "x")).isInstanceOf(NullPointerException.class);
    }

    @Test
    void expectedOutcomesCarryNoStackTrace() {
        assertThat(new NotFoundException("x").getStackTrace()).isEmpty();
    }
}
