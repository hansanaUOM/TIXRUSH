package com.tixrush.tixrush_backend.inventory.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.Test;

import com.tixrush.tixrush_backend.inventory.domain.InventoryPoolStatus;
import com.tixrush.tixrush_backend.inventory.domain.InventorySourceType;

/**
 * T026: {@code V5__create_inventory_pools.sql} only creates the {@code inventory_pools} table. It contains no statement
 * that could change or remove existing objects or data, so applying it to a database that already holds data (e.g.
 * the developer's {@code tixrush_db}) only adds an empty table. Its CHECKs accept exactly the Java enum names. No
 * database.
 */
class InventoryMigrationScriptTest {

    private static final String V5 = "/db/migration/V5__create_inventory_pools.sql";

    @Test
    void v5OnlyCreatesTheInventoryPoolsTable() throws IOException {
        List<String> statements = statements(readScript());

        assertThat(statements).hasSize(1);
        assertThat(statements.get(0)).startsWith("create table inventory_pools (");
        assertThat(statements.get(0))
                .doesNotContain("alter table", "drop ", "delete ", "update ", "insert ", "truncate ", "rename ",
                        "cascade", "set null");
    }

    @Test
    void sourceIsPolymorphicWithoutAForeignKeyAndUniqueOnlyTogetherWithItsType() throws IOException {
        String statement = statements(readScript()).get(0);

        assertThat(statement).doesNotContain("foreign key", "references");
        assertThat(statement).contains("constraint uk_inventory_pools_source unique (source_type, source_id)");
        assertThat(statement).doesNotContain("unique (source_id)");
    }

    @Test
    void enumChecksListExactlyTheJavaConstantNames() throws IOException {
        String script = readScript();

        assertThat(script).contains("CAST(source_type AS BINARY) IN ("
                + quotedNames(InventorySourceType.values()) + ")");
        assertThat(script).contains("CAST(status AS BINARY) IN (" + quotedNames(InventoryPoolStatus.values()) + ")");
    }

    private static String quotedNames(Enum<?>[] constants) {
        return String.join(", ", Arrays.stream(constants).map(c -> "'" + c.name() + "'").toList());
    }

    private static String readScript() throws IOException {
        try (InputStream in = InventoryMigrationScriptTest.class.getResourceAsStream(V5)) {
            assertThat(in).as(V5).isNotNull();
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
