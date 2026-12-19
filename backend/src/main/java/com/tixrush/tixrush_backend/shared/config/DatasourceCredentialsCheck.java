package com.tixrush.tixrush_backend.shared.config;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * Fails application startup with a clear message when the database password is missing or blank.
 *
 * <p>Spring Boot's property binding leaves an unresolved placeholder such as {@code ${DB_PASSWORD}} as literal
 * text, which would otherwise be sent to MySQL as the password and surface only as a misleading
 * "Access denied" error. This check runs as a {@link BeanFactoryPostProcessor}, i.e. before the DataSource is
 * created. The password value itself is never logged.
 */
@Configuration(proxyBeanMethods = false)
public class DatasourceCredentialsCheck {

    static final String PASSWORD_PROPERTY = "spring.datasource.password";

    @Bean
    static BeanFactoryPostProcessor datasourcePasswordRequired(Environment environment) {
        return beanFactory -> verifyPasswordConfigured(environment);
    }

    static void verifyPasswordConfigured(Environment environment) {
        String password;
        try {
            password = environment.getProperty(PASSWORD_PROPERTY);
        } catch (IllegalArgumentException unresolvedPlaceholder) {
            throw new IllegalStateException(missingPasswordMessage(environment), unresolvedPlaceholder);
        }
        if (password == null || password.isBlank()) {
            throw new IllegalStateException(missingPasswordMessage(environment));
        }
    }

    private static String missingPasswordMessage(Environment environment) {
        String variable = environment.matchesProfiles("test") ? "TEST_DB_PASSWORD" : "DB_PASSWORD";
        return "Database password is not configured: set " + variable
                + " in backend/.env (copy backend/.env.example) or as an environment variable."
                + " See README.md, section 'Configuration and environment variables'.";
    }
}
