package com.tixrush.tixrush_backend.shared.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

/** Unit tests: no database or Spring context required. */
class DatasourceCredentialsCheckTest {

    @Test
    void failsWhenPasswordPlaceholderIsUnresolved() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty(DatasourceCredentialsCheck.PASSWORD_PROPERTY, "${DB_PASSWORD}");

        assertThatThrownBy(() -> DatasourceCredentialsCheck.verifyPasswordConfigured(environment))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("DB_PASSWORD")
                .hasMessageContaining("backend/.env");
    }

    @Test
    void failsWhenPasswordIsBlank() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty(DatasourceCredentialsCheck.PASSWORD_PROPERTY, "   ");

        assertThatThrownBy(() -> DatasourceCredentialsCheck.verifyPasswordConfigured(environment))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("DB_PASSWORD");
    }

    @Test
    void failsWhenPasswordIsAbsent() {
        assertThatThrownBy(() -> DatasourceCredentialsCheck.verifyPasswordConfigured(new MockEnvironment()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void namesTestVariableUnderTestProfile() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty(DatasourceCredentialsCheck.PASSWORD_PROPERTY, "${TEST_DB_PASSWORD}");
        environment.setActiveProfiles("test");

        assertThatThrownBy(() -> DatasourceCredentialsCheck.verifyPasswordConfigured(environment))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("TEST_DB_PASSWORD");
    }

    @Test
    void passesWhenPasswordIsConfigured() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("DB_PASSWORD", "not-a-real-password")
                .withProperty(DatasourceCredentialsCheck.PASSWORD_PROPERTY, "${DB_PASSWORD}");

        assertThatCode(() -> DatasourceCredentialsCheck.verifyPasswordConfigured(environment))
                .doesNotThrowAnyException();
    }
}
