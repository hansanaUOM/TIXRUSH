-- V4__create_flash_sales_and_sale_products.sql (task T024)
-- Flash sales and their products, owned by the catalog module (plan §4.1). Never edit this file once applied; add a
-- new migration. Creates only these two tables: users, events, ticket_categories and every earlier object are left
-- untouched. Inventory pools are NOT created here: they belong to the inventory module and are created on publish
-- (T026/T028).
--
-- Conventions (same as V2/V3, docs/architecture.md §3 and §8):
--   * Timestamps are DATETIME(6) holding UTC (decision D-11), supplied by the application from the injected UTC Clock.
--     No DEFAULT CURRENT_TIMESTAMP (it would use the MySQL session time zone).
--   * Enum-name columns use ascii_bin, so the CHECK accepts only the exact Java enum constant names.
--   * Every rule the Java entities enforce is enforced again here (the database is the final authority); a CHECK
--     violation fails with MySQL error 3819.
--   * No cascading referential actions (as V3): deleting users or flash sales is not a supported operation, and MySQL
--     forbids CHECK constraints on columns used in cascading foreign keys.
--
-- flash_sales (Q-05: owned by organisers, exactly like events; the SRS's seller_id is organiser_id)
--   * organiser_id references users(id); the entity stores only the id (decision D-03). That the user has the
--     ORGANISER role is checked by the application (T025) from the authenticated token, not by the schema.
--   * Index idx_flash_sales_organiser_id serves "this organiser's flash sales" (ownership lookups, listing ordered by
--     id) and the foreign key, as idx_events_organiser_id does for events.
--   * A flash sale has no venue and no separate start time of its own: its sale window is the whole schedule.
--   * description: optional, non-blank when present, at most 5000 characters (as events.description).
--   * ck_flash_sales_sale_window: the sale ends strictly after it starts (FR-09). Context-dependent rules (window in
--     the future at publish time) are application checks of T025/T028.
--   * ck_flash_sales_status compares the BINARY value: ascii_bin is a PAD SPACE collation, so a plain IN would also
--     accept 'DRAFT ' (trailing space), which Java cannot map back to the enum. (Found by T024's tests; V3's
--     ck_events_status has the same gap and, being applied, is left unchanged.)
--
-- sale_products
--   * flash_sale_id references flash_sales(id); idx_sale_products_flash_sale_id serves "products of a flash sale"
--     (ordered by id) and the foreign key.
--   * Product names are NOT unique within a flash sale (T024 decision): the SRS lists only "product details" for
--     SaleProduct and its data-integrity rules ask for unique constraints only "where appropriate" (idempotency keys,
--     provider references, order/ticket references). Products are told apart by id and may legitimately share a name
--     with a different description (e.g. a variant). ticket_categories keep their unique name per event (T021).
--     name still uses utf8mb4_0900_as_ci like ticket_categories.name, so a later unique key, if ever decided, would
--     behave the same way without changing the column.
--   * name: non-blank, at most 100 characters, no leading/trailing whitespace (the entity strips it).
--   * description: optional, non-blank when present, at most 5000 characters.
--   * price DECIMAL(12,2) >= 0 in the platform currency (tixrush.currency, LKR; D-10); sellable_quantity INT > 0 and
--     per_user_limit INT > 0 (FR-06/FR-09) — the same types and limits as ticket_categories.

CREATE TABLE flash_sales (
    id             BIGINT       NOT NULL AUTO_INCREMENT,
    organiser_id   BIGINT       NOT NULL,
    title          VARCHAR(200) NOT NULL,
    description    TEXT         NULL,
    sale_starts_at DATETIME(6)  NOT NULL,
    sale_ends_at   DATETIME(6)  NOT NULL,
    status         VARCHAR(20)  CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    created_at     DATETIME(6)  NOT NULL,
    updated_at     DATETIME(6)  NOT NULL,
    CONSTRAINT pk_flash_sales PRIMARY KEY (id),
    CONSTRAINT fk_flash_sales_organiser FOREIGN KEY (organiser_id) REFERENCES users (id),
    INDEX idx_flash_sales_organiser_id (organiser_id),
    CONSTRAINT ck_flash_sales_title_not_blank CHECK (CHAR_LENGTH(TRIM(title)) > 0),
    CONSTRAINT ck_flash_sales_description_valid CHECK (
        description IS NULL OR (CHAR_LENGTH(TRIM(description)) > 0 AND CHAR_LENGTH(description) <= 5000)),
    CONSTRAINT ck_flash_sales_sale_window CHECK (sale_ends_at > sale_starts_at),
    CONSTRAINT ck_flash_sales_status CHECK (CAST(status AS BINARY) IN ('DRAFT', 'PUBLISHED', 'CANCELLED')),
    CONSTRAINT ck_flash_sales_updated_not_before_created CHECK (updated_at >= created_at)
) ENGINE = InnoDB
  DEFAULT CHARACTER SET utf8mb4
  COLLATE utf8mb4_0900_ai_ci;

CREATE TABLE sale_products (
    id                BIGINT        NOT NULL AUTO_INCREMENT,
    flash_sale_id     BIGINT        NOT NULL,
    name              VARCHAR(100)  CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_as_ci NOT NULL,
    description       TEXT          NULL,
    price             DECIMAL(12,2) NOT NULL,
    sellable_quantity INT           NOT NULL,
    per_user_limit    INT           NOT NULL,
    created_at        DATETIME(6)   NOT NULL,
    updated_at        DATETIME(6)   NOT NULL,
    CONSTRAINT pk_sale_products PRIMARY KEY (id),
    CONSTRAINT fk_sale_products_flash_sale FOREIGN KEY (flash_sale_id) REFERENCES flash_sales (id),
    INDEX idx_sale_products_flash_sale_id (flash_sale_id),
    CONSTRAINT ck_sale_products_name_not_blank CHECK (CHAR_LENGTH(name) > 0),
    CONSTRAINT ck_sale_products_name_trimmed CHECK (CAST(name AS BINARY) = CAST(TRIM(name) AS BINARY)),
    CONSTRAINT ck_sale_products_description_valid CHECK (
        description IS NULL OR (CHAR_LENGTH(TRIM(description)) > 0 AND CHAR_LENGTH(description) <= 5000)),
    CONSTRAINT ck_sale_products_price_non_negative CHECK (price >= 0),
    CONSTRAINT ck_sale_products_quantity_positive CHECK (sellable_quantity > 0),
    CONSTRAINT ck_sale_products_limit_positive CHECK (per_user_limit > 0),
    CONSTRAINT ck_sale_products_updated_not_before_created CHECK (updated_at >= created_at)
) ENGINE = InnoDB
  DEFAULT CHARACTER SET utf8mb4
  COLLATE utf8mb4_0900_ai_ci;
