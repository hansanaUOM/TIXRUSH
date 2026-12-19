package com.tixrush.tixrush_backend.testsupport;

import java.util.Locale;
import java.util.regex.Pattern;

import javax.sql.DataSource;

import com.zaxxer.hikari.HikariConfig;

import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * Safety net for tests: refuses any {@link DataSource} whose database name does not end with {@code _test_db}.
 *
 * <p>Registered for every Spring Boot test context through {@code src/test/resources/META-INF/spring.factories}, so it
 * also protects a test that forgets the {@code test} profile (which would otherwise resolve to the development
 * database {@code tixrush_db}). The check runs when the DataSource bean is created, before Flyway or anything else
 * opens a connection. Contexts without a DataSource (unit tests, future web slice tests) are unaffected.
 *
 * <p>Error messages name only the database, never the JDBC URL, because a URL can contain credentials.
 */
public class TestDatabaseGuard implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    static final String REQUIRED_SUFFIX = "_test_db";

    private static final String MYSQL_URL_PREFIX = "jdbc:mysql://";
    private static final Pattern DATABASE_NAME = Pattern.compile("[A-Za-z0-9_$]+");

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        context.getBeanFactory().addBeanPostProcessor(new DataSourceCheck());
    }

    /** Fails unless the JDBC URL is a MySQL URL naming a database that ends with {@code _test_db}. */
    public static void requireTestDatabaseUrl(String jdbcUrl) {
        String databaseName = databaseName(jdbcUrl);
        if (databaseName == null) {
            throw new IllegalStateException("Refusing to start the test datasource: could not determine a MySQL"
                    + " database name from the configured JDBC URL. Tests require a URL like"
                    + " jdbc:mysql://localhost:3306/tixrush_test_db (check TEST_DB_URL).");
        }
        requireTestDatabaseName(databaseName);
    }

    /** Fails unless the database name ends with {@code _test_db} (case-insensitive, as on Windows MySQL). */
    public static void requireTestDatabaseName(String databaseName) {
        if (databaseName == null || !databaseName.toLowerCase(Locale.ROOT).endsWith(REQUIRED_SUFFIX)) {
            throw new IllegalStateException("Refusing to use database '" + databaseName + "' in tests: the test"
                    + " database name must end with '" + REQUIRED_SUFFIX + "' (for example tixrush_test_db)."
                    + " Integration tests must run with the 'test' profile and TEST_DB_URL must point to the test"
                    + " database, never to tixrush_db.");
        }
    }

    /** Extracts the database name from {@code jdbc:mysql://host[:port]/name[?params]}, or {@code null}. */
    static String databaseName(String jdbcUrl) {
        if (jdbcUrl == null || !jdbcUrl.startsWith(MYSQL_URL_PREFIX)) {
            return null;
        }
        String rest = jdbcUrl.substring(MYSQL_URL_PREFIX.length());
        int query = rest.indexOf('?');
        if (query >= 0) {
            rest = rest.substring(0, query);
        }
        int slash = rest.indexOf('/');
        if (slash < 0) {
            return null;
        }
        String name = rest.substring(slash + 1);
        return DATABASE_NAME.matcher(name).matches() ? name : null;
    }

    private static final class DataSourceCheck implements BeanPostProcessor {

        @Override
        public Object postProcessAfterInitialization(Object bean, String beanName) {
            if (bean instanceof HikariConfig hikari) {
                requireTestDatabaseUrl(hikari.getJdbcUrl());
            } else if (bean instanceof DataSource) {
                // Fail closed: a DataSource type whose URL cannot be inspected is not allowed in tests.
                throw new IllegalStateException("Refusing to start the test datasource: unsupported DataSource type "
                        + bean.getClass().getName() + "; cannot verify that it targets a *" + REQUIRED_SUFFIX
                        + " database.");
            }
            return bean;
        }
    }
}
