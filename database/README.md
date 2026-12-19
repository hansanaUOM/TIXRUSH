# database/

This folder holds **local database bootstrap scripts**. These are one-off SQL scripts that a developer runs manually,
as a MySQL administrator such as `root`, to prepare a local MySQL 8.4 server for TixRush.

| Script | Purpose |
|---|---|
| [`local/01_create_databases_and_user.sql`](local/01_create_databases_and_user.sql) | Creates the databases and the application account (task T003) |

## This is not where the schema lives

| | Bootstrap scripts (this folder) | Flyway migrations |
|---|---|---|
| Location | `database/` | `backend/src/main/resources/db/migration/` (currently only `V1__baseline.sql`, comment-only) |
| Purpose | Create databases and users on a developer machine | Create and evolve tables, indexes and constraints |
| Run by | You, manually, once per machine | The backend automatically at startup (and in tests) |
| Privileges | MySQL administrator | The application user `tixrush_app` |
| Naming | Descriptive (e.g. `01_create_databases_and_user.sql`) | `V<number>__<description>.sql` |
| Edited after use? | May be updated (written to be idempotent) | **Never** edit an applied migration; add a new one |

Do not create application tables here or by hand in MySQL Workbench. All tables are created by Flyway migrations, so
every environment (local, test, CI, hosted) ends up with the same schema. After running the bootstrap script, both
databases are **empty**, and that is expected. The first time the backend starts (`tixrush_db`) or the tests run
(`tixrush_test_db`), Flyway creates its `flyway_schema_history` table in that database and records the applied
migrations. How to check this is described in the root README, section "Checking the migration history".

---

## Local setup: databases and application user

### What the script creates

| Item | Name | Used for |
|---|---|---|
| Application database | `tixrush_db` | The running backend (`DB_URL` default) |
| Test database | `tixrush_test_db` | Automated tests only (Spring `test` profile, `TEST_DB_*` variables; see the root README). Tests may wipe its data. |
| Application account | `'tixrush_app'@'localhost'` | Used by the backend and the tests (`DB_USERNAME` default) |

Both databases use character set `utf8mb4` with collation `utf8mb4_0900_ai_ci`.

### Why the account is limited to two databases

The backend should never be able to read or damage anything else on your MySQL server, such as other projects or
the `mysql` system database. The script therefore grants privileges **only** on `tixrush_db.*` and
`tixrush_test_db.*`, with no global privileges. The privileges granted are:

- **Data:** `SELECT`, `INSERT`, `UPDATE`, `DELETE`.
- **Schema changes Flyway needs:** `CREATE`, `ALTER`, `DROP`, `INDEX`, `REFERENCES`. `DROP` is also what allows
  `TRUNCATE` during test cleanup.
- **Views:** `CREATE VIEW`, `SHOW VIEW`.

It does not grant `GRANT OPTION`, triggers, events, stored routines, `LOCK TABLES` or temporary tables. If a later
task really needs one of these, it adds a new numbered script here.

### Before you start

1. Make sure the MySQL 8.4 service is running (PowerShell):
   ```powershell
   Get-Service MySQL84
   ```
   `Status` should be `Running`. If it is `Stopped`, see [Troubleshooting](#troubleshooting).
2. Choose a strong password for `tixrush_app` (for example 16+ characters from a password manager).
   **Avoid the characters `'` (single quote) and `\` (backslash).** They need escaping inside SQL strings and
   would break the script.
3. You will also put this password into `backend/.env` or your PowerShell session as `DB_PASSWORD`. See the root
   README.

### Method A — MySQL Workbench (preferred)

1. Open **MySQL Workbench** and connect to your local server as **`root`** (the connection on `localhost:3306`).
2. Choose **File → Open SQL Script…** and open
   `database\local\01_create_databases_and_user.sql` from this repository.
3. In the SQL editor, find `IDENTIFIED BY 'CHANGE_ME'` and replace **only** `CHANGE_ME` with your password. Keep the
   single quotes around it.
4. Click the **lightning-bolt icon** ("Execute the selected portion of the script or everything"), or press
   **Ctrl+Shift+Enter**. Make sure no text is selected, so the whole script runs.
5. **Do not save the edited script** (no Ctrl+S). Saving would write your real password into a file that Git could
   commit. To be safe, press **Ctrl+Z** until `CHANGE_ME` is back, then close the tab and answer **Don't Save** if
   asked.
   - Workbench can keep snapshots of open editor tabs in its own settings folder under `%APPDATA%\MySQL\Workbench`.
     That folder is outside the repository and cannot be committed, but undoing the edit before closing avoids
     leaving the password there.

**What success looks like** in the **Output** panel at the bottom:

- every statement has a **green tick**;
- the `SELECT ... FROM information_schema.SCHEMATA` result grid shows two rows, `tixrush_db` and `tixrush_test_db`,
  both `utf8mb4` / `utf8mb4_0900_ai_ci`;
- the `SHOW GRANTS` result grid shows three rows:
  - ``GRANT USAGE ON *.* TO `tixrush_app`@`localhost` `` (USAGE means "no privileges", which is correct);
  - ``GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, DROP, REFERENCES, INDEX, ALTER, CREATE VIEW, SHOW VIEW ON `tixrush_db`.* TO ...``;
  - the same line for `` `tixrush_test_db`.* ``.

The privilege order shown by MySQL may differ from the script. That's fine.

**Running it a second time** is safe. You'll see **yellow warning triangles** instead of errors:

- `1007 Can't create database 'tixrush_db'; database exists`
- `3163 Authorization ID 'tixrush_app'@'localhost' already exists.`

These warnings are expected. Red error icons are not; see [Troubleshooting](#troubleshooting).

### Method B — `mysql.exe` command line

This method reads the new password with a hidden prompt, substitutes it into the script **in memory only**, and
pipes the result to `mysql.exe`. The password never appears in the command line, your PowerShell history, or any file.

Run these commands from the **repository root** in PowerShell:

```powershell
$mysql = "C:\Program Files\MySQL\MySQL Server 8.4\bin\mysql.exe"
$secure = Read-Host "New password for tixrush_app" -AsSecureString
$appPassword = [System.Net.NetworkCredential]::new('', $secure).Password
(Get-Content -Raw database\local\01_create_databases_and_user.sql).Replace('CHANGE_ME', $appPassword) | & $mysql -u root -p --table
Remove-Variable appPassword, secure
```

- **First prompt:** the **new** `tixrush_app` password (typed characters are hidden).
- **`Enter password:`** is MySQL asking for your **root** password.
- **Success:** a table with the two databases and their `utf8mb4` settings, followed by the `SHOW GRANTS` table
  described in Method A. On a second run, warnings are not printed, because the command-line client stays quiet
  about them unless they're errors.

If `mysql.exe` reports an error instead of asking for the root password, use Method A. As a fallback, you can copy
the script to a folder **outside** the repository (for example `$env:TEMP`), edit the copy, run it with
`& $mysql -u root -p -e "source $env:TEMP\01_create_databases_and_user.sql"`, and then delete the copy.

### Verify the application account

Run this in PowerShell and enter the **`tixrush_app`** password when prompted:

```powershell
& "C:\Program Files\MySQL\MySQL Server 8.4\bin\mysql.exe" -u tixrush_app -p -e "SHOW DATABASES;"
```

Expected output:

```
+--------------------+
| Database           |
+--------------------+
| information_schema |
| performance_schema |
| tixrush_db         |
| tixrush_test_db    |
+--------------------+
```

`information_schema` is always visible, and `performance_schema` is normally visible to every account. The important
points are that **`tixrush_db` and `tixrush_test_db` are listed** and that **no other databases** (such as `mysql`,
`sys` or other projects) appear.

Optional extra checks with the same account:

```powershell
& "C:\Program Files\MySQL\MySQL Server 8.4\bin\mysql.exe" -u tixrush_app -p -e "SHOW GRANTS;"
& "C:\Program Files\MySQL\MySQL Server 8.4\bin\mysql.exe" -u tixrush_app -p -e "SELECT COUNT(*) FROM mysql.user;"
```

The first command shows the three grant lines. The second should **fail** with
`ERROR 1142 (42000): SELECT command denied to user 'tixrush_app'@'localhost' for table 'user'`, which proves the
account cannot read other databases.

### If `tixrush_app` already exists with a different password

`CREATE USER IF NOT EXISTS` **never changes the password of an account that already exists**. It only issues
warning 3163. So if you created `tixrush_app` earlier, the script leaves its old password in place, and the
password you typed in step 3 is **not** applied. The script deliberately doesn't change passwords silently.

What to do:

- **You know the existing password:** keep using it as `DB_PASSWORD`. Nothing else is needed.
- **You want to set a new password:** run this single statement as `root` in Workbench, with your new password, and
  don't save it to any file:
  ```sql
  ALTER USER 'tixrush_app'@'localhost' IDENTIFIED BY 'your-new-password';
  ```
  Then update `DB_PASSWORD` (and later `TEST_DB_PASSWORD`) wherever you keep it.

To check whether the account exists, run this as `root`:
`SELECT user, host, plugin FROM mysql.user WHERE user = 'tixrush_app';`.

**If a database already existed with a different character set:** `CREATE DATABASE IF NOT EXISTS` leaves it
unchanged. The script's final `SELECT` shows the current settings. If they're not `utf8mb4` /
`utf8mb4_0900_ai_ci` and the database is still empty, run
`ALTER DATABASE tixrush_db CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;` (and the same for
`tixrush_test_db`) as `root`.

### Troubleshooting

| Symptom | Likely cause | What to do |
|---|---|---|
| `ERROR 2003 (HY000): Can't connect to MySQL server on 'localhost:3306'` | The `MySQL84` service is stopped | `Get-Service MySQL84`; start it from an **Administrator** PowerShell with `Start-Service MySQL84`, or from `services.msc`. Keep the old `MySQL80` service stopped, because both use port 3306. |
| `ERROR 1045 (28000): Access denied for user 'root'@'localhost'` | Wrong root password | Re-enter the root password you set when installing MySQL 8.4. |
| `ERROR 1045 (28000): Access denied for user 'tixrush_app'@'localhost'` when verifying | Wrong password, or the account existed already with an older password | See [If `tixrush_app` already exists…](#if-tixrush_app-already-exists-with-a-different-password). |
| `Access denied ... 'tixrush_app'@'127.0.0.1'` (note the IP instead of `localhost`) | The server has `skip_name_resolve` enabled, so TCP connections aren't matched to `localhost` accounts | Rare on default installs. Check with `SELECT @@skip_name_resolve;` as root. If it is `1`, ask for an additional `'tixrush_app'@'127.0.0.1'` account to be added in a follow-up task. |
| `ERROR 1064` syntax error near the password | The password contains `'` or `\` | Choose a password without those characters. |
| `mysql.exe` not recognised | Wrong path | Check `Test-Path "C:\Program Files\MySQL\MySQL Server 8.4\bin\mysql.exe"`. |

The backend's JDBC URL already contains `allowPublicKeyRetrieval=true`, which the MySQL 8.4 default authentication
plugin (`caching_sha2_password`) needs for local non-SSL connections. No plugin change is needed.
