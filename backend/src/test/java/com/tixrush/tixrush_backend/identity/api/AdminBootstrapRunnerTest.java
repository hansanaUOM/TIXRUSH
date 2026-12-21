package com.tixrush.tixrush_backend.identity.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.tixrush.tixrush_backend.identity.application.AdminBootstrapService;
import com.tixrush.tixrush_backend.identity.domain.EmailAddress;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.DefaultApplicationArguments;

/**
 * Configuration handling of the admin bootstrap with the real Bean Validation rules of registration and a mocked
 * service. Startup behaviour of the whole application is covered by {@code AdminBootstrapIT}.
 */
class AdminBootstrapRunnerTest {

    private static final String PASSWORD = "test-only-Bootstrap-Passw0rd";
    private static final ValidatorFactory VALIDATOR_FACTORY = Validation.buildDefaultValidatorFactory();
    private static final Validator VALIDATOR = VALIDATOR_FACTORY.getValidator();

    private final AdminBootstrapService service = mock(AdminBootstrapService.class);

    @AfterAll
    static void closeValidatorFactory() {
        VALIDATOR_FACTORY.close();
    }

    private void run(String email, String password) {
        new AdminBootstrapRunner(new AdminBootstrapProperties(email, password), service, VALIDATOR)
                .run(new DefaultApplicationArguments());
    }

    @ParameterizedTest
    @CsvSource(value = {"NULL, NULL", "'', ''", "'  ', '   '", "NULL, ''"}, nullValues = "NULL")
    void doesNothingWhenNeitherVariableIsSet(String email, String password) {
        run(email, password);
        verifyNoInteractions(service);
    }

    @Test
    void onlyEmailSetFailsNamingTheMissingPasswordVariable() {
        assertThatThrownBy(() -> run("admin@example.com", ""))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("partially configured")
                .hasMessageEndingWith("Missing or blank: ADMIN_BOOTSTRAP_PASSWORD.")
                .message().doesNotContain("admin@example.com");
        verifyNoInteractions(service);
    }

    @Test
    void onlyPasswordSetFailsNamingTheMissingEmailVariableWithoutShowingThePassword() {
        assertThatThrownBy(() -> run(null, PASSWORD))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageEndingWith("Missing or blank: ADMIN_BOOTSTRAP_EMAIL.")
                .message().doesNotContain(PASSWORD);
        verifyNoInteractions(service);
    }

    @ParameterizedTest
    @ValueSource(strings = {"not-an-email", "two@@example.com", "admin@", "spaces in@example.com"})
    void invalidEmailFailsWithoutShowingTheValue(String email) {
        assertThatThrownBy(() -> run(email, PASSWORD))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ADMIN_BOOTSTRAP_EMAIL is invalid")
                .message().doesNotContain(email).doesNotContain(PASSWORD);
        verifyNoInteractions(service);
    }

    @Test
    void overLongEmailFails() {
        String email = "a".repeat(250) + "@example.com";
        assertThatThrownBy(() -> run(email, PASSWORD))
                .hasMessageContaining("ADMIN_BOOTSTRAP_EMAIL is invalid")
                .hasMessageContaining("254");
        verifyNoInteractions(service);
    }

    @Test
    void passwordShorterThanRegistrationAllowsFails() {
        assertThatThrownBy(() -> run("admin@example.com", "short7!"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ADMIN_BOOTSTRAP_PASSWORD is invalid (must be at least 8 characters)")
                .message().doesNotContain("short7!");
        verifyNoInteractions(service);
    }

    @Test
    void passwordOverTheBcryptByteLimitFailsEvenWithFewCharacters() {
        String password = "é".repeat(37); // 37 characters, 74 UTF-8 bytes
        assertThatThrownBy(() -> run("admin@example.com", password))
                .hasMessageContaining("ADMIN_BOOTSTRAP_PASSWORD is invalid (must not be longer than 72 bytes")
                .message().doesNotContain(password);
        verifyNoInteractions(service);
    }

    @Test
    void passwordAtTheByteLimitIsAccepted() {
        String password = "a".repeat(72);
        run("admin@example.com", password);
        verify(service).bootstrapAdmin(EmailAddress.of("admin@example.com"), password);
    }

    @Test
    void validSettingsAreNormalisedLikeRegistrationAndPassedOn() {
        run("  Root.Admin@Example.COM \t", PASSWORD);
        verify(service).bootstrapAdmin(EmailAddress.of("root.admin@example.com"), PASSWORD);
    }

    @Test
    void passwordIsUsedExactlyAsConfigured() {
        // Like registration: never trimmed (only an all-blank value counts as "not set").
        run("admin@example.com", " " + PASSWORD + " ");
        verify(service).bootstrapAdmin(EmailAddress.of("admin@example.com"), " " + PASSWORD + " ");
    }

    @Test
    void propertiesNeverShowThePassword() {
        assertThat(new AdminBootstrapProperties("admin@example.com", PASSWORD).toString())
                .contains("admin@example.com").contains("<hidden>").doesNotContain(PASSWORD);
        assertThat(new AdminBootstrapProperties(null, "").toString()).contains("<not set>");
    }
}
