package com.tixrush.tixrush_backend.shared.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;

import org.hibernate.exception.ConstraintViolationException;
import org.hibernate.exception.ConstraintViolationException.ConstraintKind;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

/** T023: {@link UniqueConstraintViolations} recognises exactly the named unique key and nothing else. */
class UniqueConstraintViolationsTest {

    private static final String KEY = "uk_ticket_categories_event_name";

    private static DataIntegrityViolationException viaHibernate(ConstraintKind kind, String constraintName) {
        SQLException sql = new SQLIntegrityConstraintViolationException("x", "23000", 1062);
        return new DataIntegrityViolationException("x",
                new ConstraintViolationException("x", sql, "sql", kind, constraintName));
    }

    private static DataIntegrityViolationException viaJdbc(int errorCode, String message) {
        return new DataIntegrityViolationException("x",
                new SQLIntegrityConstraintViolationException(message, "23000", errorCode));
    }

    @Test
    void recognisesTheNamedUniqueKeyQualifiedOrNotInAnyCase() {
        assertThat(UniqueConstraintViolations.isViolationOf(viaHibernate(ConstraintKind.UNIQUE,
                "ticket_categories.uk_ticket_categories_event_name"), KEY)).isTrue();
        assertThat(UniqueConstraintViolations.isViolationOf(viaHibernate(ConstraintKind.UNIQUE,
                "UK_TICKET_CATEGORIES_EVENT_NAME"), KEY)).isTrue();
        assertThat(UniqueConstraintViolations.isViolationOf(viaJdbc(1062,
                "Duplicate entry '5-VIP' for key 'ticket_categories.uk_ticket_categories_event_name'"), KEY)).isTrue();
    }

    @Test
    void ignoresOtherKeysOtherKindsAndOtherErrors() {
        assertThat(UniqueConstraintViolations.isViolationOf(viaHibernate(ConstraintKind.UNIQUE,
                "ticket_categories.PRIMARY"), KEY)).isFalse();
        assertThat(UniqueConstraintViolations.isViolationOf(viaHibernate(ConstraintKind.FOREIGN_KEY,
                "ticket_categories.uk_ticket_categories_event_name"), KEY)).isFalse();
        assertThat(UniqueConstraintViolations.isViolationOf(viaJdbc(1062,
                "Duplicate entry '1' for key 'ticket_categories.PRIMARY'"), KEY)).isFalse();
        assertThat(UniqueConstraintViolations.isViolationOf(viaJdbc(1062,
                "Duplicate entry 'x' for key 'uk_ticket_categories_event_name_other'"), KEY)).isFalse();
        assertThat(UniqueConstraintViolations.isViolationOf(viaJdbc(1452,
                "Cannot add or update a child row: uk_ticket_categories_event_name"), KEY)).isFalse();
        assertThat(UniqueConstraintViolations.isViolationOf(new DataIntegrityViolationException("no cause"), KEY))
                .isFalse();
    }
}
