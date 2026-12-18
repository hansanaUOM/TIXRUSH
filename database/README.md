# database/

This folder holds **local database bootstrap scripts**. These are one-off SQL scripts that a developer runs manually,
as a MySQL administrator such as `root`, to prepare a local MySQL 8.4 server for TixRush:

- create the databases (`tixrush_db` for the application, `tixrush_test_db` for automated integration tests);
- create the application user (`tixrush_app`) and grant it access to those two databases only.

These scripts are planned in task **T003** (`database/local/`). They must never contain real passwords. Use
placeholders such as `CHANGE_ME` and type the real value in MySQL Workbench without saving the file.

## This is not where the schema lives

| | Bootstrap scripts (this folder) | Flyway migrations |
|---|---|---|
| Location | `database/` | `backend/src/main/resources/db/migration/` (from task T005) |
| Purpose | Create databases and users on a developer machine | Create and evolve tables, indexes and constraints |
| Run by | You, manually, once per machine | The backend automatically at startup (and in tests) |
| Privileges | MySQL administrator | The application user `tixrush_app` |
| Naming | Descriptive (e.g. `01_create_databases_and_user.sql`) | `V<number>__<description>.sql` |
| Edited after use? | May be updated (written to be idempotent) | **Never** edit an applied migration; add a new one |

Do not create application tables here or by hand in MySQL Workbench. All tables are created by Flyway migrations, so
every environment (local, test, CI, hosted) ends up with the same schema.
