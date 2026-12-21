-- V3__create_events_and_ticket_categories.sql (task T021)
-- Events and their ticket categories, owned by the catalog module (plan §4.1). Never edit this file once applied;
-- add a new migration. Creates only these two tables: users and every earlier object are left untouched.
-- Inventory pools are NOT created here: they belong to the inventory module and are created on publish (T026/T027).
--
-- Conventions (same as V2, docs/architecture.md §3):
--   * Timestamps are DATETIME(6) holding UTC (decision D-11), supplied by the application from the injected UTC Clock.
--     No DEFAULT CURRENT_TIMESTAMP (it would use the MySQL session time zone).
--   * Enum-name columns use ascii_bin, so the CHECK accepts only the exact Java enum constant names.
--   * Every rule the Java entities enforce is enforced again here (the database is the final authority). MySQL 8.0.16+
--     (the project uses 8.4) enforces CHECK constraints; a violation fails with error 3819.
--   * The rules use no cascading referential actions: MySQL forbids CHECK constraints on columns used in
--     ON UPDATE/ON DELETE CASCADE / SET NULL foreign keys, and deleting users or events is not a supported operation.
--
-- events
--   * organiser_id references users(id). The catalog module stores only the id (decision D-03: no JPA association to
--     the identity module's User entity); the foreign key guarantees that the organiser exists and stops a user with
--     events from being deleted. That the user has the ORGANISER role is checked by the application (T022), from the
--     authenticated token, not by the schema.
--   * Index idx_events_organiser_id serves "this organiser's events" (ownership lookups, T022 listing). InnoDB
--     secondary indexes contain the primary key, so (organiser_id) also serves ORDER BY id within one organiser.
--     It is also the index the foreign key needs (declared explicitly so it has a stable name).
--   * description is optional (NULL) but, when present, not blank; at most 5000 characters (fits TEXT's 65,535 bytes
--     even with 4-byte utf8mb4 characters).
--   * ck_events_sale_window: a sale must end strictly after it starts (FR-09). Further schedule rules (e.g. the event
--     starting after the sale opens, the window ending in the future at publish time) are application checks of
--     T022/T027, because they depend on context the schema does not have (the current time, the operation).
--
-- ticket_categories
--   * event_id references events(id). uk_ticket_categories_event_name (event_id, name) makes a category name unique
--     within one event; its leftmost column also makes it the index for "categories of an event" and for the
--     foreign key, so no separate event_id index is needed. The same name may be used by different events.
--   * name uses utf8mb4_0900_as_ci explicitly (not the schema default): "VIP" and "vip" count as the same name
--     (case-insensitive), while names differing in accents stay distinct (accent-sensitive), as for users.email.
--     ck_ticket_categories_name_trimmed rejects leading/trailing spaces (0900 collations are NO PAD, so "VIP " would
--     otherwise be a different name than "VIP"); the entity strips names before storing them.
--   * price DECIMAL(12,2) in the single platform currency (tixrush.currency, default LKR; decision D-10, Q-02).
--     The currency is configuration, not a column. price >= 0 (free tickets are allowed).
--   * sellable_quantity > 0 and per_user_limit > 0 (FR-06/FR-09). Whether the limit may exceed the quantity, and
--     editing rules, are application concerns of T023.

CREATE TABLE events (
    id              BIGINT       NOT NULL AUTO_INCREMENT,
    organiser_id    BIGINT       NOT NULL,
    title           VARCHAR(200) NOT NULL,
    description     TEXT         NULL,
    venue           VARCHAR(200) NOT NULL,
    event_starts_at DATETIME(6)  NOT NULL,
    sale_starts_at  DATETIME(6)  NOT NULL,
    sale_ends_at    DATETIME(6)  NOT NULL,
    status          VARCHAR(20)  CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    created_at      DATETIME(6)  NOT NULL,
    updated_at      DATETIME(6)  NOT NULL,
    CONSTRAINT pk_events PRIMARY KEY (id),
    CONSTRAINT fk_events_organiser FOREIGN KEY (organiser_id) REFERENCES users (id),
    INDEX idx_events_organiser_id (organiser_id),
    CONSTRAINT ck_events_title_not_blank CHECK (CHAR_LENGTH(TRIM(title)) > 0),
    CONSTRAINT ck_events_description_valid CHECK (
        description IS NULL OR (CHAR_LENGTH(TRIM(description)) > 0 AND CHAR_LENGTH(description) <= 5000)),
    CONSTRAINT ck_events_venue_not_blank CHECK (CHAR_LENGTH(TRIM(venue)) > 0),
    CONSTRAINT ck_events_sale_window CHECK (sale_ends_at > sale_starts_at),
    CONSTRAINT ck_events_status CHECK (status IN ('DRAFT', 'PUBLISHED', 'CANCELLED')),
    CONSTRAINT ck_events_updated_not_before_created CHECK (updated_at >= created_at)
) ENGINE = InnoDB
  DEFAULT CHARACTER SET utf8mb4
  COLLATE utf8mb4_0900_ai_ci;

CREATE TABLE ticket_categories (
    id                BIGINT        NOT NULL AUTO_INCREMENT,
    event_id          BIGINT        NOT NULL,
    name              VARCHAR(100)  CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_as_ci NOT NULL,
    price             DECIMAL(12,2) NOT NULL,
    sellable_quantity INT           NOT NULL,
    per_user_limit    INT           NOT NULL,
    created_at        DATETIME(6)   NOT NULL,
    updated_at        DATETIME(6)   NOT NULL,
    CONSTRAINT pk_ticket_categories PRIMARY KEY (id),
    CONSTRAINT fk_ticket_categories_event FOREIGN KEY (event_id) REFERENCES events (id),
    CONSTRAINT uk_ticket_categories_event_name UNIQUE (event_id, name),
    CONSTRAINT ck_ticket_categories_name_not_blank CHECK (CHAR_LENGTH(name) > 0),
    CONSTRAINT ck_ticket_categories_name_trimmed CHECK (CAST(name AS BINARY) = CAST(TRIM(name) AS BINARY)),
    CONSTRAINT ck_ticket_categories_price_non_negative CHECK (price >= 0),
    CONSTRAINT ck_ticket_categories_quantity_positive CHECK (sellable_quantity > 0),
    CONSTRAINT ck_ticket_categories_limit_positive CHECK (per_user_limit > 0),
    CONSTRAINT ck_ticket_categories_updated_not_before_created CHECK (updated_at >= created_at)
) ENGINE = InnoDB
  DEFAULT CHARACTER SET utf8mb4
  COLLATE utf8mb4_0900_ai_ci;
