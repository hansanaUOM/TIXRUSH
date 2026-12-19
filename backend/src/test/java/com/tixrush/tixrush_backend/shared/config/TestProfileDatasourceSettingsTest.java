package com.tixrush.tixrush_backend.shared.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;

import com.tixrush.tixrush_backend.testsupport.TestDatabaseGuard;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.ResourcePropertySource;
import org.springframework.mock.env.MockEnvironment;

/**
 * Proves, without a database, that the {@code test} profile never falls back to the development settings: the real
 * {@code application.properties} and {@code application-test.properties} are loaded with the same precedence Spring
 * Boot uses, while the "environment" contains only development {@code DB_*} values.
 */
class TestProfileDatasourceSettingsTest {

    private MockEnvironment environment;

    @BeforeEach
    void loadRealPropertyFilesWithDevelopmentVariablesOnly() throws IOException {
        // MockEnvironment's own source plays the role of OS environment variables (highest precedence).
        environment = new MockEnvironment()
                .withProperty("DB_URL", "jdbc:mysql://localhost:3306/tixrush_db")
                .withProperty("DB_USERNAME", "dev_user")
                .withProperty("DB_PASSWORD", "dev-password-must-not-be-used");
        environment.getPropertySources().addLast(
                new ResourcePropertySource(new ClassPathResource("application-test.properties")));
        environment.getPropertySources().addLast(
                new ResourcePropertySource(new ClassPathResource("application.properties")));
        environment.setActiveProfiles("test");
    }

    @Test
    void testProfileTargetsTestDatabaseEvenWhenDevelopmentUrlIsSet() {
        String url = environment.getProperty("spring.datasource.url");

        assertThat(url).contains("/tixrush_test_db?");
        TestDatabaseGuard.requireTestDatabaseUrl(url);
        assertThat(environment.getProperty("spring.datasource.username")).isEqualTo("tixrush_app");
    }

    @Test
    void missingTestPasswordFailsClearlyInsteadOfUsingDevelopmentPassword() {
        assertThatThrownBy(() -> DatasourceCredentialsCheck.verifyPasswordConfigured(environment))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("TEST_DB_PASSWORD")
                .hasMessageNotContaining("dev-password-must-not-be-used");
    }

    @Test
    void testVariablesOverrideDefaults() {
        environment.setProperty("TEST_DB_URL", "jdbc:mysql://ci-host:3306/tixrush_test_db");
        environment.setProperty("TEST_DB_USERNAME", "ci_user");
        environment.setProperty("TEST_DB_PASSWORD", "ci-password");

        assertThat(environment.getProperty("spring.datasource.url")).isEqualTo("jdbc:mysql://ci-host:3306/tixrush_test_db");
        assertThat(environment.getProperty("spring.datasource.username")).isEqualTo("ci_user");
        assertThat(environment.getProperty("spring.datasource.password")).isEqualTo("ci-password");
    }
}
