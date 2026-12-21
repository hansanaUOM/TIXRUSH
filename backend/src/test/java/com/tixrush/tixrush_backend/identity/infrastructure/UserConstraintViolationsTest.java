package com.tixrush.tixrush_backend.identity.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;

import org.hibernate.exception.ConstraintViolationException;
import org.hibernate.exception.ConstraintViolationException.ConstraintKind;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;

/**
 * Classification rules with hand-built exception chains shaped like the ones observed from MySQL/Hibernate (see the
 * class javadoc of {@link UserConstraintViolations}). The real chains are exercised in {@code UserConstraintViolationsIT}.
 */
class UserConstraintViolationsTest {

    private static DataIntegrityViolationException viaHibernate(String constraintName, ConstraintKind kind, int code) {
        SQLException sql = new SQLIntegrityConstraintViolationException("mysql message", "23000", code);
        return new DataIntegrityViolationException("x",
                new ConstraintViolationException("could not execute statement", sql, kind, constraintName));
    }

    private static DataIntegrityViolationException viaJdbc(String mysqlMessage, int code) {
        return new DuplicateKeyException("x", new SQLIntegrityConstraintViolationException(mysqlMessage, "23000", code));
    }

    @Test
    void recognisesTheEmailUniqueKeyQualifiedOrNot() {
        assertThat(UserConstraintViolations.isDuplicateEmail(
                viaHibernate("users.uk_users_email", ConstraintKind.UNIQUE, 1062))).isTrue();
        assertThat(UserConstraintViolations.isDuplicateEmail(
                viaHibernate("uk_users_email", ConstraintKind.UNIQUE, 1062))).isTrue();
        assertThat(UserConstraintViolations.isDuplicateEmail(
                viaHibernate("USERS.UK_USERS_EMAIL", ConstraintKind.UNIQUE, 1062))).isTrue();
    }

    @Test
    void otherConstraintsAreNotDuplicateEmails() {
        assertThat(UserConstraintViolations.isDuplicateEmail(
                viaHibernate("users.PRIMARY", ConstraintKind.UNIQUE, 1062))).isFalse();
        assertThat(UserConstraintViolations.isDuplicateEmail(
                viaHibernate("users.uk_users_email_v2", ConstraintKind.UNIQUE, 1062))).isFalse();
        assertThat(UserConstraintViolations.isDuplicateEmail(
                viaHibernate("ck_users_email_normalised", ConstraintKind.CHECK, 3819))).isFalse();
        assertThat(UserConstraintViolations.isDuplicateEmail(
                viaHibernate("uk_users_email", ConstraintKind.OTHER, 1062))).isFalse();
    }

    @Test
    void jdbcFallbackReadsTheKeyNameFromMysqlsMessage() {
        assertThat(UserConstraintViolations.isDuplicateEmail(
                viaJdbc("Duplicate entry 'a@x.test' for key 'users.uk_users_email'", 1062))).isTrue();
        assertThat(UserConstraintViolations.isDuplicateEmail(
                viaJdbc("Duplicate entry 'a@x.test' for key 'uk_users_email'", 1062))).isTrue();
        assertThat(UserConstraintViolations.isDuplicateEmail(
                viaJdbc("Duplicate entry '1' for key 'users.PRIMARY'", 1062))).isFalse();
        assertThat(UserConstraintViolations.isDuplicateEmail(
                viaJdbc("Duplicate entry 'x' for key 'users.uk_users_email_v2'", 1062))).isFalse();
        assertThat(UserConstraintViolations.isDuplicateEmail(
                viaJdbc("Column 'display_name' cannot be null", 1048))).isFalse();
    }

    @Test
    void exceptionWithoutDatabaseCauseIsNotADuplicateEmail() {
        assertThat(UserConstraintViolations.isDuplicateEmail(new DataIntegrityViolationException("x"))).isFalse();
    }
}
