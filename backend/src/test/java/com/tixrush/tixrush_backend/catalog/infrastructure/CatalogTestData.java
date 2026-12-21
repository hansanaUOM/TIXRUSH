package com.tixrush.tixrush_backend.catalog.infrastructure;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Instant;
import java.util.Objects;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;

import com.tixrush.tixrush_backend.catalog.domain.Event;
import com.tixrush.tixrush_backend.catalog.domain.FlashSale;

/**
 * Test data for the catalog repository ITs. Users are inserted with plain SQL, not through the identity module's
 * entity or repository: catalog references organisers by id only (decision D-03), and so do its tests.
 */
final class CatalogTestData {

    static final Instant CREATED = Instant.parse("2026-12-21T08:00:00.123456Z");
    static final Instant SALE_START = Instant.parse("2027-01-10T10:00:00Z");
    static final Instant SALE_END = Instant.parse("2027-01-20T10:00:00Z");
    static final Instant EVENT_START = Instant.parse("2027-02-01T18:30:00Z");

    private CatalogTestData() {
    }

    /** Inserts an active ORGANISER account and returns its id. */
    static long insertOrganiser(JdbcTemplate jdbcTemplate, String email) {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement insert = connection.prepareStatement("""
                    INSERT INTO users (email, password_hash, display_name, role, status, created_at, updated_at)
                    VALUES (?, '{bcrypt}test-hash', 'Organiser', 'ORGANISER', 'ACTIVE',
                            '2026-12-20 00:00:00.000000', '2026-12-20 00:00:00.000000')""",
                    Statement.RETURN_GENERATED_KEYS);
            insert.setString(1, email);
            return insert;
        }, keys);
        return Objects.requireNonNull(keys.getKey()).longValue();
    }

    static Event draftEvent(long organiserId, String title) {
        return new Event(organiserId, title, "Description of " + title, "Nelum Pokuna, Colombo", EVENT_START,
                SALE_START, SALE_END, CREATED);
    }

    static FlashSale draftFlashSale(long organiserId, String title) {
        return new FlashSale(organiserId, title, "Description of " + title, SALE_START, SALE_END, CREATED);
    }
}
