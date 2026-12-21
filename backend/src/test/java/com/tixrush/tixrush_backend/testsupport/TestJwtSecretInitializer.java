package com.tixrush.tixrush_backend.testsupport;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;

import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.MapPropertySource;

/**
 * Gives every Spring Boot test context a random, valid {@code tixrush.jwt.secret} (T016), so no signing key is ever
 * committed (not even a test one) and tests never depend on, or use, a developer's real {@code JWT_SECRET}.
 *
 * <p>One key per test JVM (stable across cached contexts). Registered for all Spring Boot test contexts in the
 * test-only {@code META-INF/spring.factories}, like {@link TestDatabaseGuard}. {@code ApplicationContextRunner}-based
 * tests do not use it, which is what the startup-failure tests for missing/invalid secrets rely on. Tests that need a
 * token obtain the application's {@code JwtEncoder} bean, so they never handle the key itself.
 */
public class TestJwtSecretInitializer implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    static final String PROPERTY = "tixrush.jwt.secret";
    private static final String RANDOM_SECRET = randomSecret();

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        context.getEnvironment().getPropertySources()
                .addFirst(new MapPropertySource("testJwtSecret", Map.of(PROPERTY, RANDOM_SECRET)));
    }

    private static String randomSecret() {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        return Base64.getEncoder().encodeToString(key);
    }
}
