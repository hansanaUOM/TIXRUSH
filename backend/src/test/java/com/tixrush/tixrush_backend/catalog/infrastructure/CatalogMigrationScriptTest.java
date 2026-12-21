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
 * T021/T024: {@code V3__create_events_and_ticket_categories.sql} and {@code V4__create_flash_sales_and_sale_products.sql}
 * each only create their two new catalog tables. They contain no statement that could change or remove existing
 * objects or data (users, events, earlier migrations), so applying them to a database that already holds data (e.g. the
 * developer's {@code tixrush_db}) only adds empty tables. No database.
 */
class CatalogMigrationScriptTest {

    private static final String V3 = "/db/migration/V3__create_events_and_ticket_categories.sql";
    private static final String V4 = "/db/migration/V4__create_flash_sales_and_sale_products.sql";

    @Test
    void v3OnlyCreatesTheEventsAndTicketCategoriesTables() throws IOException {
        assertOnlyCreates(V3, "events", "ticket_categories");
    }

    @Test
    void v4OnlyCreatesTheFlashSalesAndSaleProductsTables() throws IOException {
        assertOnlyCreates(V4, "flash_sales", "sale_products");
    }

    private static void assertOnlyCreates(String script, String firstTable, String secondTable) throws IOException {
        List<String> statements = statements(readScript(script));

        assertThat(statements).hasSize(2);
        assertThat(statements.get(0)).startsWith("create table " + firstTable + " (");
        assertThat(statements.get(1)).startsWith("create table " + secondTable + " (");
        assertThat(String.join("\n", statements))
                .doesNotContain("alter table", "drop ", "delete ", "update ", "insert ", "truncate ", "rename ",
                        "on delete cascade", "on update cascade", "set null");
    }

    private static String readScript(String script) throws IOException {
        try (InputStream in = CatalogMigrationScriptTest.class.getResourceAsStream(script)) {
            assertThat(in).as(script).isNotNull();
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
