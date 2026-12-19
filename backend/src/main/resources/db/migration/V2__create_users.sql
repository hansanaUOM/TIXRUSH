-- V2__create_users.sql (task T013)
-- User accounts owned by the identity module (plan §4.1). Never edit this file once applied; add a new migration.
--
-- email
--   * Stored normalised by the application (com.tixrush.tixrush_backend.identity.domain.EmailAddress:
--     strip surrounding whitespace, lower-case with Locale.ROOT). Length 254 = maximum usable address length.
--   * Collation is set EXPLICITLY to utf8mb4_0900_as_ci instead of inheriting the schema default (currently
--     utf8mb4_0900_ai_ci on the local server, but not guaranteed on every server). _ci makes uk_users_email
--     case-insensitive in MySQL itself; _as keeps it accent-sensitive, so distinct addresses such as
--     "jose@..." and "josé@..." are not treated as duplicates (they would be under _ai_ci).
--   * ck_users_email_normalised: the stored value must equal LOWER(TRIM(value)), compared byte-for-byte (a plain
--     comparison would itself be case-insensitive under _ci). So the "stored lower-case" rule is also enforced by
--     the database, not only by Java code.
--
-- role / status
--   * ascii_bin: exact, case-sensitive values, so the CHECK constraints accept only the Java enum constant names
--     (e.g. 'customer' is rejected; under a _ci collation it would pass the CHECK and break enum mapping).
--
-- created_at / updated_at
--   * DATETIME(6) holding UTC (decision D-11). No DEFAULT CURRENT_TIMESTAMP: that would use the MySQL session time
--     zone (the local server's is SYSTEM, i.e. not UTC). The application always supplies both values from the
--     injected UTC Clock.

CREATE TABLE users (
    id            BIGINT       NOT NULL AUTO_INCREMENT,
    email         VARCHAR(254) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_as_ci NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    display_name  VARCHAR(100) NOT NULL,
    role          VARCHAR(20)  CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    status        VARCHAR(20)  CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    created_at    DATETIME(6)  NOT NULL,
    updated_at    DATETIME(6)  NOT NULL,
    CONSTRAINT pk_users PRIMARY KEY (id),
    CONSTRAINT uk_users_email UNIQUE (email),
    CONSTRAINT ck_users_email_not_blank CHECK (CHAR_LENGTH(email) > 0),
    CONSTRAINT ck_users_email_normalised CHECK (CAST(email AS BINARY) = CAST(LOWER(TRIM(email)) AS BINARY)),
    CONSTRAINT ck_users_password_hash_not_blank CHECK (CHAR_LENGTH(TRIM(password_hash)) > 0),
    CONSTRAINT ck_users_display_name_not_blank CHECK (CHAR_LENGTH(TRIM(display_name)) > 0),
    CONSTRAINT ck_users_role CHECK (role IN ('CUSTOMER', 'ORGANISER', 'ADMIN')),
    CONSTRAINT ck_users_status CHECK (status IN ('ACTIVE', 'SUSPENDED')),
    CONSTRAINT ck_users_updated_not_before_created CHECK (updated_at >= created_at)
) ENGINE = InnoDB
  DEFAULT CHARACTER SET utf8mb4
  COLLATE utf8mb4_0900_ai_ci;
