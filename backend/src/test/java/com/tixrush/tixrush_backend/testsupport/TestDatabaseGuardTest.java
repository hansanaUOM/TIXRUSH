package com.tixrush.tixrush_backend.testsupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import javax.sql.DataSource;

import com.zaxxer.hikari.HikariDataSource;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;

/** Unit tests: no database connection is ever opened (Hikari connects lazily, and the guard runs first). */
class TestDatabaseGuardTest {

    private static final String TEST_URL =
            "jdbc:mysql://localhost:3306/tixrush_test_db?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC";
    private static final String DEV_URL =
            "jdbc:mysql://localhost:3306/tixrush_db?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC";

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withInitializer(new TestDatabaseGuard());

    @Test
    void extractsDatabaseNameFromMySqlUrls() {
        assertThat(TestDatabaseGuard.databaseName(TEST_URL)).isEqualTo("tixrush_test_db");
        assertThat(TestDatabaseGuard.databaseName("jdbc:mysql://db.example:3307/other_test_db"))
                .isEqualTo("other_test_db");
        assertThat(TestDatabaseGuard.databaseName("jdbc:mysql://localhost:3306/")).isNull();
        assertThat(TestDatabaseGuard.databaseName("jdbc:mysql://localhost:3306")).isNull();
        assertThat(TestDatabaseGuard.databaseName("jdbc:h2:mem:tixrush_test_db")).isNull();
        assertThat(TestDatabaseGuard.databaseName(null)).isNull();
    }

    @Test
    void acceptsTestDatabase() {
        assertThatCode(() -> TestDatabaseGuard.requireTestDatabaseUrl(TEST_URL)).doesNotThrowAnyException();
        assertThatCode(() -> TestDatabaseGuard.requireTestDatabaseName("TIXRUSH_TEST_DB")).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            DEV_URL,
            "jdbc:mysql://localhost:3306/tixrush_test_db_copy",
            "jdbc:mysql://localhost:3306/",
            "jdbc:postgresql://localhost:5432/tixrush_test_db"})
    void rejectsAnythingButATestDatabase(String url) {
        assertThatThrownBy(() -> TestDatabaseGuard.requireTestDatabaseUrl(url))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("_test_db");
    }

    @Test
    void errorMessageNeverContainsTheJdbcUrl() {
        String urlWithSecret = "jdbc:mysql://localhost:3306/tixrush_db?password=s3cret";

        assertThatThrownBy(() -> TestDatabaseGuard.requireTestDatabaseUrl(urlWithSecret))
                .hasMessageContaining("tixrush_db")
                .hasMessageNotContaining("s3cret")
                .hasMessageNotContaining("jdbc:");
    }

    @Test
    void contextWithDevelopmentDataSourceFailsBeforeConnecting() {
        contextRunner.withBean(DataSource.class, () -> hikari(DEV_URL)).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).rootCause()
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Refusing to use database 'tixrush_db'");
        });
    }

    @Test
    void contextWithTestDataSourceStarts() {
        contextRunner.withBean(DataSource.class, () -> hikari(TEST_URL)).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(DataSource.class);
        });
    }

    @Test
    void contextWithUninspectableDataSourceFailsClosed() {
        contextRunner.withBean(DataSource.class, SimpleDriverDataSource::new).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("unsupported DataSource type");
        });
    }

    @Test
    void contextWithoutDataSourceIsUnaffected() {
        contextRunner.run(context -> assertThat(context).hasNotFailed());
    }

    private static HikariDataSource hikari(String url) {
        HikariDataSource dataSource = new HikariDataSource();
        dataSource.setJdbcUrl(url);
        return dataSource;
    }
}
