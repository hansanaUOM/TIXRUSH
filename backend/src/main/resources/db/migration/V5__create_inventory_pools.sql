-- V5__create_inventory_pools.sql (task T026)
-- Inventory pools, owned by the inventory module (plan D-12, §4.1). Never edit this file once applied; add a new
-- migration. Creates only this one table: users, events, ticket_categories, flash_sales, sale_products and every
-- earlier object are left untouched.
--
-- One pool holds the authoritative stock counters of one sellable item: a ticket category (T021) or a sale product
-- (T024). Pools are provisioned when the event or flash sale is PUBLISHED (T027/T028), never for drafts: while a draft
-- is edited its sellable_quantity is configuration, not stock. Holds, releases and confirmations (T031) change the
-- counters with single conditional UPDATEs (D-13); the CHECK constraints below are the last line of defence that
-- makes an oversell or a lost unit impossible even if application code is wrong.
--
-- Conventions (same as V2-V4, docs/architecture.md §3 and §8):
--   * Timestamps are DATETIME(6) holding UTC (decision D-11), supplied by the application from the injected UTC Clock.
--     No DEFAULT CURRENT_TIMESTAMP (it would use the MySQL session time zone).
--   * Enum-name columns use ascii_bin, and their CHECKs compare the BINARY value: ascii_bin is a PAD SPACE collation,
--     so a plain IN would also accept 'ACTIVE ' (trailing space), which Java cannot map back to the enum (as V4).
--   * Every rule the Java entity enforces is enforced again here (the database is the final authority); a CHECK
--     violation fails with MySQL error 3819.
--
-- Polymorphic source: (source_type, source_id) identifies the item, e.g. ('TICKET_CATEGORY', 7) is
-- ticket_categories.id = 7 and ('SALE_PRODUCT', 7) is sale_products.id = 7.
--   * There is deliberately NO foreign key from source_id: one ordinary foreign key can reference only one table, and
--     source_id points into ticket_categories or sale_products depending on source_type. The catalog module, which
--     owns both tables, creates the pool in the same transaction as the publish (T027/T028) from a row it has just
--     locked, so the referenced row exists when the pool is created; catalogue items of a published sale are never
--     deleted (deletion is draft-only, T023/T025). Splitting into two nullable FK columns or two tables was not
--     chosen: every later table (reservations, tickets, usage) references one pool id, whatever its source.
--   * uk_inventory_pools_source makes (source_type, source_id) unique: at most one pool per ticket category and one
--     per sale product, while the same numeric id may exist once for each source type. Under concurrency it is the
--     authority against duplicate pools (no read-before-insert). It also serves the lookup by source (T029/T030
--     availability), so no further index is needed: pools are otherwise read and updated by primary key (T031).
--     source_id alone is NOT unique.
--
-- Quantities (INT like sellable_quantity; the sum in the invariant is evaluated by MySQL in BIGINT arithmetic, so it
-- cannot overflow):
--   * total_quantity     units the pool will ever sell (the source's sellable_quantity at publish time)
--   * available_quantity units that can still be held
--   * held_quantity      units held by active reservations (PENDING_PAYMENT / PAYMENT_PROCESSING)
--   * sold_quantity      units of confirmed orders
--   * ck_inventory_pools_quantities_balance: available + held + sold = total, always (SRS §4.1 invariant, D-12).
--     Together with the four non-negative CHECKs no unit can be created, lost, or allocated twice.
-- status: ACTIVE (holds allowed) or CLOSED (sale cancelled, T027/T028: no new holds; counters still move for
-- releases/confirmations of existing holds).

CREATE TABLE inventory_pools (
    id                 BIGINT      NOT NULL AUTO_INCREMENT,
    source_type        VARCHAR(20) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    source_id          BIGINT      NOT NULL,
    total_quantity     INT         NOT NULL,
    available_quantity INT         NOT NULL,
    held_quantity      INT         NOT NULL,
    sold_quantity      INT         NOT NULL,
    status             VARCHAR(20) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    created_at         DATETIME(6) NOT NULL,
    updated_at         DATETIME(6) NOT NULL,
    CONSTRAINT pk_inventory_pools PRIMARY KEY (id),
    CONSTRAINT uk_inventory_pools_source UNIQUE (source_type, source_id),
    CONSTRAINT ck_inventory_pools_source_type CHECK (
        CAST(source_type AS BINARY) IN ('TICKET_CATEGORY', 'SALE_PRODUCT')),
    CONSTRAINT ck_inventory_pools_source_id_positive CHECK (source_id > 0),
    CONSTRAINT ck_inventory_pools_total_non_negative CHECK (total_quantity >= 0),
    CONSTRAINT ck_inventory_pools_available_non_negative CHECK (available_quantity >= 0),
    CONSTRAINT ck_inventory_pools_held_non_negative CHECK (held_quantity >= 0),
    CONSTRAINT ck_inventory_pools_sold_non_negative CHECK (sold_quantity >= 0),
    CONSTRAINT ck_inventory_pools_quantities_balance CHECK (
        available_quantity + held_quantity + sold_quantity = total_quantity),
    CONSTRAINT ck_inventory_pools_status CHECK (CAST(status AS BINARY) IN ('ACTIVE', 'CLOSED')),
    CONSTRAINT ck_inventory_pools_updated_not_before_created CHECK (updated_at >= created_at)
) ENGINE = InnoDB
  DEFAULT CHARACTER SET utf8mb4
  COLLATE utf8mb4_0900_ai_ci;
