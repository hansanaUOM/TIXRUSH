package com.tixrush.tixrush_backend.testsupport;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

/**
 * Marks a MySQL integration test (decision D-21): the full application context under the {@code test} profile,
 * connected to {@code tixrush_test_db} through the {@code TEST_DB_*} settings, with Flyway migrations applied.
 *
 * <p>Name the class {@code *IT} so that Maven Failsafe runs it during {@code .\mvnw.cmd verify} (and Surefire skips
 * it during {@code .\mvnw.cmd test}). A {@link DatabaseCleaner} bean is available for resetting table contents.
 * Tests that do not need MySQL must not use this annotation; see {@code SharedKernelConfigurationTest} for a
 * database-free Spring context test.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Inherited
@SpringBootTest
@ActiveProfiles("test")
@Import(DatabaseCleaner.class)
public @interface MySqlIntegrationTest {
}
