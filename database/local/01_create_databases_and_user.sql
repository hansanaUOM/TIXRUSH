-- =====================================================================================
-- TixRush - local database bootstrap (task T003)
--
-- Creates, on a LOCAL development MySQL 8.4 server:
--   * tixrush_db        - application database
--   * tixrush_test_db   - database used only by automated integration tests
--   * 'tixrush_app'@'localhost' - application account, limited to the two databases above
--
-- Run as a MySQL administrator (e.g. root). See database/README.md for step-by-step instructions.
--
-- !!! PASSWORD PLACEHOLDER !!!
-- Replace CHANGE_ME below with your own strong password ONLY in your SQL editor / in memory.
-- Do NOT save the edited file: this script is committed to Git and must never contain a real password.
-- Avoid the characters '  and  \  in the password (they need escaping inside SQL string literals).
--
-- Idempotent: safe to run more than once.
--   * CREATE DATABASE IF NOT EXISTS  -> on re-run: warning 1007 "database exists", nothing changes.
--   * CREATE USER IF NOT EXISTS      -> on re-run: warning 3163 "Authorization ID ... already exists".
--                                       The EXISTING PASSWORD IS NOT CHANGED (see database/README.md).
--   * GRANT                          -> re-granting existing privileges is a no-op.
--
-- This script creates NO tables. Tables are created and managed by Flyway migrations
-- (backend/src/main/resources/db/migration), introduced in task T005.
-- =====================================================================================

-- 1. Databases ------------------------------------------------------------------------
-- Note: if a database already exists with a different character set, IF NOT EXISTS leaves it
-- unchanged. database/README.md shows how to check this.
CREATE DATABASE IF NOT EXISTS tixrush_db
    CHARACTER SET utf8mb4
    COLLATE utf8mb4_0900_ai_ci;

CREATE DATABASE IF NOT EXISTS tixrush_test_db
    CHARACTER SET utf8mb4
    COLLATE utf8mb4_0900_ai_ci;

-- 2. Application account --------------------------------------------------------------
-- Uses the MySQL 8.4 default authentication plugin (caching_sha2_password).
CREATE USER IF NOT EXISTS 'tixrush_app'@'localhost'
    IDENTIFIED BY 'CHANGE_ME';

-- 3. Privileges: ONLY on the two TixRush databases (no global privileges) ---------------
-- DML for the application, plus the DDL Flyway migrations need (CREATE/ALTER/DROP/INDEX/
-- REFERENCES; DROP is also required for TRUNCATE in integration-test cleanup) and view support.
-- Deliberately not granted: GRANT OPTION, TRIGGER, EVENT, CREATE ROUTINE, ALTER ROUTINE,
-- EXECUTE, LOCK TABLES, CREATE TEMPORARY TABLES. Add a new numbered script if a later task needs one.
GRANT SELECT, INSERT, UPDATE, DELETE,
      CREATE, ALTER, DROP, INDEX, REFERENCES,
      CREATE VIEW, SHOW VIEW
    ON tixrush_db.* TO 'tixrush_app'@'localhost';

GRANT SELECT, INSERT, UPDATE, DELETE,
      CREATE, ALTER, DROP, INDEX, REFERENCES,
      CREATE VIEW, SHOW VIEW
    ON tixrush_test_db.* TO 'tixrush_app'@'localhost';

-- GRANT takes effect immediately; FLUSH PRIVILEGES is not needed.

-- 4. Show the result (read-only) ------------------------------------------------------
SELECT SCHEMA_NAME, DEFAULT_CHARACTER_SET_NAME, DEFAULT_COLLATION_NAME
FROM information_schema.SCHEMATA
WHERE SCHEMA_NAME IN ('tixrush_db', 'tixrush_test_db');

SHOW GRANTS FOR 'tixrush_app'@'localhost';
