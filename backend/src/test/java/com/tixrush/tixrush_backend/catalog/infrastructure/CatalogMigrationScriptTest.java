package com.tixrush.tixrush_backend.catalog.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.Test;

/**
 * T021: {@code V3__create_events_and_ticket_categories.sql} only creates the two new catalog tables. It contains no
 * statement that could change or remove existing objects or data (users, earlier migrations), so applying it to a
 * database that already holds users (e.g. the developer's {@code tixrush_db}) only adds empty tables. No database.
 */
class CatalogMigrationScriptTest {

    private static final String SCRIPT = "/db/migration/V3__create_events_and_ticket_categories.sql";

    @Test
    void v3OnlyCreatesTheEventsAndTicketCategoriesTables() throws IOException {
        List<String> statements = statements(readScript());

        assertThat(statements).hasSize(2);
        assertThat(statements.get(0)).startsWith("create table events (");
        assertThat(statements.get(1)).startsWith("create table ticket_categories (");
        assertThat(String.join("\n", statements))
                .doesNotContain("alter table", "drop ", "delete ", "update ", "insert ", "truncate ", "rename ",
                        "on delete cascade", "on update cascade");
    }

    private static String readScript() throws IOException {
        try (InputStream in = CatalogMigrationScriptTest.class.getResourceAsStream(SCRIPT)) {
            assertThat(in).as(SCRIPT).isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** Statements without comment lines, lower-cased with whitespace collapsed. */
    private static List<String> statements(String script) {
        String withoutComments = script.lines()
                .filter(line -> !line.strip().startsWith("--"))
                .reduce("", (a, b) -> a + "\n" + b);
        return Arrays.stream(withoutComments.split(";"))
                .map(s -> s.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT))
                .filter(s -> !s.isEmpty())
                .toList();
    }
}
