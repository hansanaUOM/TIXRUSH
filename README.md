# TixRush

**Beat the rush. Secure your spot.**

TixRush is a high-demand ticketing and flash-sale reservation platform. It focuses on one hard problem: **many
people trying to buy a small amount of stock at the same moment**. The system has to stay correct while that happens.

> **Project status: early development.** The repository contains the project scaffolding (a Spring Boot backend and a
> Next.js frontend) and the engineering plan. **None of the features described below are implemented yet.** Progress
> is tracked task by task in [`IMPLEMENTATION_PLAN.md`](IMPLEMENTATION_PLAN.md). This README will be updated as
> features land. It will not claim anything that has not been built and verified.

---

## Contents

- [Overview](#overview)
- [The problem](#the-problem)
- [Planned features](#planned-features)
- [Key engineering challenges](#key-engineering-challenges)
- [Technology stack](#technology-stack)
- [Architecture](#architecture)
- [Project structure](#project-structure)
- [Prerequisites](#prerequisites)
- [Local development setup](#local-development-setup)
- [Configuration and environment variables](#configuration-and-environment-variables)
- [Database and migrations](#database-and-migrations)
- [Running the backend](#running-the-backend)
- [Running the frontend](#running-the-frontend)
- [Testing and verification](#testing-and-verification)
- [API documentation](#api-documentation)
- [Roadmap and implementation status](#roadmap-and-implementation-status)
- [Security considerations](#security-considerations)
- [Limitations and out-of-scope features](#limitations-and-out-of-scope-features)
- [Future improvements](#future-improvements)

---

## Overview

TixRush is a responsive web application with three roles:

| Role | What they do |
|---|---|
| **Customer** | Browse events and flash sales, join a waiting room, reserve tickets/products, pay through a simulated provider, view orders and digital tickets. |
| **Organiser** | Create and publish events (with ticket categories) and flash sales (with products), set prices, stock, purchase limits and sale windows, and monitor sales. |
| **Administrator** | Manage users, view platform-wide sales, inventory, reservation, order and payment summaries, and inspect audit records. |

This is a portfolio project for a software-engineering internship. The emphasis is on correctness, automated
testing, maintainability and **measured** evidence rather than on visual polish.

## The problem

When 5,000 people try to buy the last 100 tickets at the same time, a naive "check stock, then save order"
implementation oversells. Retries and double-clicks create duplicate reservations. A payment that succeeds just as a
hold expires leaves the system in a contradictory state. TixRush is designed so that:

- confirmed plus actively held quantities **never exceed** the configured stock;
- retrying the same request **never** allocates stock twice;
- payment confirmation and hold expiry can **never both win** for the same reservation;
- duplicate or delayed payment callbacks **never** create duplicate orders or tickets.

These are design goals. They will be listed as guarantees only after the concurrency and failure tests in the plan
exist and pass.

## Planned features

All of the following are **planned and not yet implemented**:

- Registration and login with JWT-based, role-based access control.
- Organiser management of events, ticket categories, flash sales and products, with a draft → published → cancelled lifecycle.
- Public catalogue showing live availability and sale status.
- Temporary inventory holds with automatic expiry.
- Per-customer purchase limits and idempotent reservation requests.
- A simulated payment provider covering success, failure, timeout, delayed callbacks and duplicate callbacks.
- Orders and unique digital ticket references.
- A virtual waiting room with expiring admission tokens.
- Organiser sales monitoring and an administrator dashboard.
- Health checks, correlation IDs, structured logs and business metrics.
- Concurrency tests and load tests with recorded results.

## Key engineering challenges

| Challenge | Planned approach |
|---|---|
| Concurrency-safe inventory | MySQL is the source of truth. Stock is allocated with a single conditional `UPDATE ... WHERE available_quantity >= :qty` and the affected-row count is checked. `CHECK` constraints enforce `available + held + sold = total`. |
| Temporary holds | Each reservation has an `expires_at`. A background worker claims due holds with `SELECT ... FOR UPDATE SKIP LOCKED` and releases each one exactly once, using conditional state transitions. |
| Reservation lifecycle | An explicit state machine (`PENDING_PAYMENT`, `PAYMENT_PROCESSING`, `CONFIRMED`, `EXPIRED`, `CANCELLED`, `PAYMENT_FAILED`). Every transition is a conditional update, so only one competing transition can succeed. |
| Idempotency | A required `Idempotency-Key` header, unique database constraints scoped per user, and request fingerprints that detect a reused key with a different payload. |
| Payments | A simulated provider that sends HMAC-signed callbacks. The provider is never called inside a database transaction. Callbacks are deduplicated, and there is at most one order per reservation, enforced by a `UNIQUE` constraint. |
| Waiting room | Queue entries in MySQL with hashed, expiring admission tokens, admitted in controlled batches. Redis is considered only if measurements justify it. |
| Background reliability | Idempotent scheduled jobs and a transactional outbox. Jobs are safe to retry, safe to run on several instances at once, and safe across restarts. |
| Evidence | A JUnit concurrency test (100 units against hundreds of parallel requests), followed by k6 load tests that record throughput, p50/p95/p99 latency, error rates and the test environment. |

The full design, with its reasoning, is in [`IMPLEMENTATION_PLAN.md`](IMPLEMENTATION_PLAN.md) (sections 3 and 4).

## Technology stack

| Layer | Technology (versions as currently in the repository) |
|---|---|
| Frontend | Next.js 16.5 (App Router), React 19.3, TypeScript 5, Tailwind CSS 4.3, ESLint 10; Vitest 5 + React Testing Library 16 (jsdom) for unit tests |
| Backend | Java 21, Spring Boot 4.2.1 (Web MVC, Data JPA, Actuator, Bean Validation), Spring Security 7.2 (OAuth2 Resource Server, HS256 JWT via Nimbus JOSE), springdoc-openapi 3.3 (Swagger UI, local `api-docs` profile only), Maven wrapper; CI on GitHub Actions |
| Database | MySQL Community Server 8.4 LTS (InnoDB), Flyway 12 schema migrations |
| Planned additions | Playwright, k6 |
| Deliberately deferred | Docker / Docker Compose and hosting (a later phase), Redis (only if justified), RabbitMQ (no current need) |

## Architecture

TixRush is a **modular monolith**: a single Spring Boot application divided into business modules with clear
boundaries. Only the backend talks to MySQL. The Next.js frontend talks to the backend over a versioned REST API
(`/api/v1`). Business rules are not implemented in Next.js.

**Planned architecture.** This diagram shows the target design, not current functionality:

```mermaid
flowchart LR
    Browser["Browser"] --> Next["Next.js frontend<br/>(Server + Client Components,<br/>thin session/proxy routes)"]
    Next -->|"REST /api/v1 (JWT)"| API

    subgraph Backend["Spring Boot modular monolith"]
        API["API layer<br/>(controllers, DTOs, validation, errors)"]
        API --> Identity["identity"]
        API --> Catalog["catalog"]
        API --> Reservation["reservation"]
        API --> Payment["payment"]
        API --> Order["order"]
        API --> Admission["admission (waiting room)"]
        API --> Admin["admin / audit"]
        Reservation --> Inventory["inventory"]
        Payment --> Reservation
        Payment --> Order
        Jobs["Scheduled jobs<br/>(hold expiry, payment timeout,<br/>outbox publisher, admission)"] --> Reservation
        Jobs --> Notification["notification"]
        Sim["Simulated payment provider"] -->|"signed callbacks"| API
        Payment --> Sim
    end

    Backend -->|"JDBC / transactions"| DB[("MySQL 8.4<br/>authoritative store")]
```

Why not microservices? Splitting the system would add network failure modes, distributed data ownership and
deployment overhead before the core reservation invariant has been proven. Possible future extraction candidates are
admission, notification and payment integration.

## Project structure

Current layout:

```
TIXRUSH/
├── backend/                 Spring Boot application (package com.tixrush.tixrush_backend)
│   ├── src/main/java/...    Application code: one package per module (structure only so far) + shared kernel
│   ├── src/main/resources/  application.properties; db/migration/ holds Flyway migrations
│   ├── src/test/java/...    Tests
│   ├── pom.xml
│   └── mvnw, mvnw.cmd       Maven wrapper
├── frontend/                Next.js application
│   ├── src/app/             App Router routes and layouts (currently a placeholder home page)
│   ├── src/components/      Reusable UI components shared across features (empty for now)
│   ├── src/features/        Feature-specific components and logic (empty for now)
│   ├── src/lib/             Shared utilities and configuration (config.ts: server-only settings)
│   ├── public/              Static assets
│   └── package.json
├── database/                Local database bootstrap scripts (local/01_create_databases_and_user.sql; see database/README.md)
├── docs/                    SRS PDF, requirements summary (requirements-summary.md), engineering docs
├── CLAUDE.md                Instructions for the AI coding assistant used in this project
├── IMPLEMENTATION_PLAN.md   Roadmap, decisions, task status
└── README.md
```

Backend module packages under `com.tixrush.tixrush_backend`: `shared`, `identity`, `catalog`, `inventory`,
`reservation`, `payment`, `order`, `admission`, `notification`, `audit`, `admin`. Each package currently contains
only a `package-info.java` describing its responsibility; `shared` also holds the shared kernel (UTC `Clock` bean,
`tixrush.*` configuration root, datasource password check). Module boundaries and dependency rules are documented in
[`docs/architecture.md`](docs/architecture.md).

## Prerequisites

Development uses Windows 11 and PowerShell. Docker is **not** required.

| Tool | Version used | Check with |
|---|---|---|
| JDK | 21 (Temurin 21.0.12 verified) | `java -version` |
| Node.js | 22.x (22.19.0 verified) | `node -v` |
| npm | 10.x (10.9.3 verified) | `npm -v` |
| MySQL Community Server | 8.4 LTS (8.4.13 verified) | `& "C:\Program Files\MySQL\MySQL Server 8.4\bin\mysql.exe" --version` |
| MySQL Workbench | any recent | — |
| Git | any recent | `git --version` |

Maven does not need to be installed. The project uses the included Maven wrapper (`mvnw.cmd`).

## Local development setup

1. **Clone the repository** and open it in VS Code.
2. **Start MySQL.** Make sure the `MySQL84` Windows service is running:
   ```powershell
   Get-Service MySQL84
   ```
   If an older `MySQL80` service is also installed, keep it stopped. Both use port 3306.
3. **Create the databases and the application user.** Run
   [`database/local/01_create_databases_and_user.sql`](database/local/01_create_databases_and_user.sql) as `root`.
   It creates `tixrush_db`, the test database `tixrush_test_db`, and the user `tixrush_app`, which can access only
   those two databases. Follow [`database/README.md`](database/README.md) step by step: use MySQL Workbench or
   `mysql.exe`, replace the `CHANGE_ME` password placeholder only in the editor, and never save the script with a
   real password. The script is safe to run more than once. Note that it does not change the password of an
   existing `tixrush_app` account.
4. **Configure the backend.** Copy `backend/.env.example` to `backend/.env` and fill in `DB_PASSWORD` and
   `TEST_DB_PASSWORD`. See [Setting up `backend/.env`](#setting-up-backendenv).
5. **Install frontend dependencies:**
   ```powershell
   cd frontend
   npm install
   ```
6. **Run the backend and frontend** as described below.

## Configuration and environment variables

Configuration is kept out of the code, and secrets are never committed.

Backend variables:

| Variable | Default | Used by | Notes |
|---|---|---|---|
| `DB_URL` | `jdbc:mysql://localhost:3306/tixrush_db?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC` | Running application | JDBC URL of the development database |
| `DB_USERNAME` | `tixrush_app` | Running application | |
| `DB_PASSWORD` | *(none, required)* | Running application | Startup fails with `Database password is not configured: set DB_PASSWORD ...` if it's missing or empty |
| `TEST_DB_URL` | `jdbc:mysql://localhost:3306/tixrush_test_db?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC` | Automated tests (`test` profile) | |
| `TEST_DB_USERNAME` | `tixrush_app` | Automated tests | |
| `TEST_DB_PASSWORD` | *(none, required for tests)* | Automated tests | No fallback to `DB_PASSWORD` |
| `LOG_STRUCTURED_FORMAT` | *(empty)* | Running application | Empty: readable text logs. `logstash`, `ecs` or `gelf`: one JSON object per log line (Spring Boot structured logging) |
| `JWT_SECRET` | *(none, required)* | Running application | HS256 key for login tokens: base64 of at least 32 random bytes (see above). Startup fails with `JWT signing key is not configured`, `JWT_SECRET is not valid base64` or `JWT_SECRET is too short` otherwise. Token lifetime is the non-secret property `tixrush.jwt.access-token-ttl` (default `PT60M`) |
| `ADMIN_BOOTSTRAP_EMAIL`, `ADMIN_BOOTSTRAP_PASSWORD` | *(empty: no bootstrap)* | Running application | Optional first administrator (see above). Set both or neither. If no `ADMIN` exists, one `ADMIN`/`ACTIVE` account is created at startup; an existing admin is never changed. Ignored by automated tests |
| `CORS_ALLOWED_ORIGINS` | `http://localhost:3000` | Running application | Comma-separated exact browser origins allowed to call `/api/**` cross-origin; spaces around entries are trimmed. Wildcards (`*`), paths and malformed values fail startup. Set but empty = no cross-origin access |

The backend listens on port `8080`.

**Platform currency.** TixRush sells in one currency, **Sri Lankan rupees (`LKR`)**. It is the non-secret property
`tixrush.currency` in `backend/src/main/resources/application.properties` (an ISO 4217 code; default `LKR`), not an
environment variable. Prices are stored as `DECIMAL(12,2)` without a currency column, so choose the currency before
real data exists: changing it never converts stored amounts. An unknown code or a currency with more than two decimal
places stops startup.

**Request tracing.** Every backend response carries an `X-Correlation-Id` header. A client may send its own ID
(letters, digits, `.`, `_`, `-`, at most 64 characters, for example `demo-123`); anything else is replaced with a
generated UUID. Error responses repeat the same ID in their `correlationId` field, and every log line written while
handling the request shows `[correlationId=<id>]` (or a `correlationId` JSON field), so a failed request can be
found in the logs.

### Setting up `backend/.env`

The backend automatically reads an ignored `backend/.env` file (Java properties format, `KEY=value`, no quotes)
through `spring.config.import=optional:file:.env[.properties]`. The path is resolved relative to the **current
directory**, so always start the backend and run its tests from inside `backend/`. Real environment variables, such
as `$env:DB_PASSWORD`, override values in the file.

```powershell
cd backend
Copy-Item .env.example .env
notepad .env
```

In `notepad`, fill in **`DB_PASSWORD`** and **`TEST_DB_PASSWORD`**. Both are the `tixrush_app` password you chose
when running the database setup script. Also fill in **`JWT_SECRET`** (since T016 the backend does not start without
it): generate your own random key in PowerShell (cryptographically secure generator; do not use
`Get-Random`, which is not) and paste the output after `JWT_SECRET=`:

```powershell
$b = New-Object byte[] 32; [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); [Convert]::ToBase64String($b)
```

`JWT_SECRET` signs login tokens. Anyone who knows it can forge tokens, so keep it private, never commit or share it,
and use a different one in any deployed environment. Changing it only means everyone has to log in again. Automated
tests generate their own random key and never read yours.

**Optional: first administrator account (T018).** To get an `ADMIN` account, also fill in
**`ADMIN_BOOTSTRAP_EMAIL`** and **`ADMIN_BOOTSTRAP_PASSWORD`** (both, or neither). Use an email that is not registered
yet and your own password (8+ characters, at most 72 bytes; never commit or share it). On the next start, if no admin
exists yet, the backend creates one and logs `Admin bootstrap: created administrator account id=…, email=…` (never the
password). Once an admin exists the two values are ignored and never change that account, so you can delete the
password line afterwards. Leave both empty to skip.

Leave the other lines unchanged unless your MySQL setup is different. Save and close. Git ignores `backend/.env`, so
never rename it or copy it elsewhere in the repository.

**Why the same account but two databases?** The `tixrush_app` account is allowed to use only `tixrush_db` and
`tixrush_test_db` (see `database/README.md`). The running application uses `tixrush_db`. Automated tests run with the
Spring `test` profile, which takes its settings only from the `TEST_DB_*` variables and points at `tixrush_test_db`.
Later tests will create and delete data freely, and the separate database keeps that away from your development
data. Tests deliberately never fall back to the `DB_*` values.

### Frontend

| Variable | Example | Notes |
|---|---|---|
| `BACKEND_API_BASE_URL` | `http://localhost:8080` | **Server-only** base address of the Spring Boot backend: an absolute `http(s)` URL with no trailing `/api/v1` (API paths are added by the code). Read and validated by `frontend/src/lib/config.ts` only when a server-side feature needs it. There is no default. Nothing uses it yet, so the placeholder home page runs without it. |

```powershell
cd frontend
Copy-Item .env.example .env.local
```

Git ignores `frontend/.env.local`. Restart `npm run dev` after changing it. There is deliberately no
`NEXT_PUBLIC_` version of the backend address, so the browser never receives it directly.

More backend variables are planned, including `PAYMENT_CALLBACK_SECRET`. Each one will be added to the example files
and documented here by the task that introduces it. The full planned list is in `IMPLEMENTATION_PLAN.md` §5.2.
Secrets must never go into `NEXT_PUBLIC_*` variables, because those are sent to the browser.

## Database and migrations

- MySQL is the authoritative store for users, catalogue, inventory, reservations, payments and orders.
- **Flyway owns the schema.** Migrations live in `backend/src/main/resources/db/migration` and are named
  `V<number>__<description>.sql` (two underscores), for example `V2__create_users.sql`. On every startup, Flyway
  applies any pending migrations to the configured datasource and records them in its own
  `flyway_schema_history` table:
  - when the application runs: `tixrush_db`;
  - when tests run (Spring `test` profile): `tixrush_test_db`.
- An applied migration is **never edited**. Every change goes in a new, higher-numbered migration. Flyway rejects
  edited migrations with a checksum validation error.
- **Hibernate only validates** (`spring.jpa.hibernate.ddl-auto=validate`). It checks that entities match the
  Flyway-created tables and never creates or alters anything.
- **Current state:** five migrations. `V1__baseline.sql` is intentionally comment-only (the migration baseline).
  `V2__create_users.sql` (T013) creates the `users` table: email unique **case-insensitively** in MySQL itself
  (explicit `utf8mb4_0900_as_ci` collation on the column, plus a CHECK that the stored email is lower-case and
  trimmed), CHECK constraints for role and status, and UTC `DATETIME(6)` timestamps.
  `V3__create_events_and_ticket_categories.sql` (T021) creates `events` (organiser foreign key to `users`, status
  `DRAFT`/`PUBLISHED`/`CANCELLED`, CHECK that the sale ends after it starts) and `ticket_categories` (foreign key to
  `events`, `DECIMAL(12,2)` price with CHECK `>= 0`, CHECKs for positive sellable quantity and per-user limit, category
  name unique per event, case-insensitively). It only adds tables; existing users are untouched.
  `V4__create_flash_sales_and_sale_products.sql` (T024) creates `flash_sales` (organiser-owned: foreign key to `users`,
  status `DRAFT`/`PUBLISHED`/`CANCELLED`, CHECK that the sale ends after it starts) and `sale_products` (foreign key to
  `flash_sales`, optional description, the same `DECIMAL(12,2)` price, quantity and per-user-limit CHECKs as ticket
  categories; product names are not required to be unique). It only adds tables; existing data is untouched.
  `V5__create_inventory_pools.sql` (T026) creates `inventory_pools`, the stock counters of one ticket category or sale
  product each (`source_type` + `source_id`, unique together; no foreign key, because one column cannot reference two
  tables). CHECK constraints make MySQL itself enforce `available + held + sold = total` with every counter `>= 0`, so
  stock cannot be oversold or lost even by a faulty write. Pools are created when an event or flash sale is published
  (T027/T028), so the table stays empty until then. It only adds a table; existing data is untouched. Further tables
  arrive with later tasks.
- Monetary values use `DECIMAL`, and all timestamps are stored in UTC.

### Checking the migration history

After running the tests (migrates `tixrush_test_db`) and starting the backend once (migrates `tixrush_db`), run this
in MySQL Workbench, connected as `root` or `tixrush_app`:

```sql
SELECT installed_rank, version, description, type, script, success, installed_on
FROM tixrush_db.flyway_schema_history
ORDER BY installed_rank;

SELECT installed_rank, version, description, type, script, success, installed_on
FROM tixrush_test_db.flyway_schema_history
ORDER BY installed_rank;
```

Each should return four rows, all with `type = SQL` and `success = 1`: version `1` (`baseline`,
`V1__baseline.sql`), `2` (`create users`), `3` (`create events and ticket categories`) and `4` (`create flash sales
and sale products`). When a database receives new
migrations, the backend log shows `Successfully applied ... migration(s) to schema ...`, and
`Schema ... is up to date. No migration necessary.` after that.

## Running the backend

Prerequisites: the `MySQL84` service is running, the database setup script has been run, and `backend/.env` is
filled in (see [Setting up `backend/.env`](#setting-up-backendenv)).

```powershell
cd backend
.\mvnw.cmd spring-boot:run
```

Wait for a log line like `Tomcat started on port 8080`, then check health from a **second** terminal:

```powershell
Invoke-RestMethod http://localhost:8080/actuator/health
```

Expected result: `status : UP`. The raw JSON contains `"status":"UP"` (observed at T014:
`{"groups":["liveness","readiness"],"status":"UP"}`), which you can also see by opening
http://localhost:8080/actuator/health in a browser. Only `health` and `info` are exposed under `/actuator`; since T014
only `GET /actuator/health` is public and `/actuator/info` answers `401`. Stop the backend with **Ctrl+C**.

### Troubleshooting backend startup

| Message | Cause and fix |
|---|---|
| `Database password is not configured: set DB_PASSWORD in backend/.env ...` | `backend/.env` is missing, `DB_PASSWORD` is empty, or you started the backend from the wrong folder. `cd backend` first, then check the file. |
| `JWT signing key is not configured` / `JWT_SECRET is not valid base64` / `JWT_SECRET is too short` | Add or fix `JWT_SECRET` in `backend/.env` (see [Setting up `backend/.env`](#setting-up-backendenv)). **If the file looks right but the error stays**, a `JWT_SECRET` environment variable is overriding it (environment variables win over `.env`). Check with `[Environment]::GetEnvironmentVariable('JWT_SECRET','User')` and `$env:JWT_SECRET`; remove a stray one with `[Environment]::SetEnvironmentVariable('JWT_SECRET', $null, 'User')`, then open a **new** terminal. |
| `Access denied for user 'tixrush_app'@'localhost' (using password: YES)` | The password in `backend/.env` doesn't match the MySQL account. Test it with `& "C:\Program Files\MySQL\MySQL Server 8.4\bin\mysql.exe" -u tixrush_app -p`. See `database/README.md` if the account was created earlier with a different password. |
| `Admin bootstrap is only partially configured …` | Only one of `ADMIN_BOOTSTRAP_EMAIL` / `ADMIN_BOOTSTRAP_PASSWORD` is set. Set both, or empty both. |
| `Admin bootstrap: ADMIN_BOOTSTRAP_… is invalid (…)` | The value breaks a registration rule (shown in brackets): valid email; password 8+ characters, at most 72 bytes. |
| `Admin bootstrap failed: the email configured in ADMIN_BOOTSTRAP_EMAIL already belongs to an existing non-admin account …` | That email is already a customer/organiser account. Bootstrap never promotes existing accounts: choose an unregistered email, or empty both variables. |
| `Communications link failure` / `Connection refused` | MySQL isn't running. Check `Get-Service MySQL84` and see `database/README.md` → Troubleshooting. |
| `Unknown database 'tixrush_db'` | The database setup script hasn't been run. |
| `Port 8080 was already in use` | Another backend instance is still running. Stop it, or find it with `Get-NetTCPConnection -LocalPort 8080`. |

## Running the frontend

```powershell
cd frontend
npm run dev
```

Open http://localhost:3000. It shows a placeholder home page with the TixRush name and tagline. No ticketing features
exist in the UI yet, and the backend doesn't need to be running. Stop the dev server with **Ctrl+C**.

Other scripts: `npm run build` (production build), `npm run start` (serve the production build), `npm run lint`
(ESLint), `npm run typecheck` (TypeScript, no output files), `npm test` (Vitest unit and component tests).

## Testing and verification

What exists today:

| Command | What it does | Status |
|---|---|---|
| `cd backend; .\mvnw.cmd compile` | Compiles the backend | Verified to succeed |
| `cd backend; .\mvnw.cmd test` | **Unit tests only** (Maven Surefire; classes named `*Test`/`*Tests`). No MySQL needed. | Verified passing (796 tests at T030), also with the database URLs pointing to an unreachable port (checked at T009). |
| `cd backend; .\mvnw.cmd verify` | Unit tests, then **MySQL integration tests** (Maven Failsafe; classes named `*IT`). They start the application with the `test` profile against `tixrush_test_db` (`TEST_DB_*` settings), apply Flyway migrations there and run Hibernate schema validation. | Verified passing (796 unit + 381 integration tests at T030) with MySQL running and `TEST_DB_PASSWORD` in `backend/.env`. Without the password the integration tests fail with `Database password is not configured: set TEST_DB_PASSWORD ...`. |
| `cd frontend; npm run lint` | ESLint | Verified to pass |
| `cd frontend; npm run typecheck` | Generates Next.js route types (`next typegen`, needed for helpers such as `LayoutProps`), then runs the TypeScript check (`tsc --noEmit`) | Verified to pass, also on a fresh checkout without `.next/` |
| `cd frontend; npm run build` | Next.js production build | Verified to pass |
| `cd frontend; npm test` | Vitest unit and component tests (`src/**/*.test.{ts,tsx}`, jsdom). No backend or database needed. | Verified to pass (2 files, 20 tests). In an interactive terminal Vitest keeps **watching** for changes after the run; press `q` to quit. Use `npx vitest run` for a single run. |

Planned testing approach (see `IMPLEMENTATION_PLAN.md` §5.3):

- **Backend unit tests** (`*Test`), for example for the reservation state machine and validation rules.
- **MySQL integration tests** (`*IT`, run with `.\mvnw.cmd verify`) against a dedicated local `tixrush_test_db`.
  These cover constraints, transactions and concurrency behaviour. Mocks are not used where database behaviour is
  what's being tested. *(Infrastructure in place since T009: `@MySqlIntegrationTest`, `DatabaseCleaner`, and a guard
  that refuses any test database whose name does not end with `_test_db`.)*
- **Concurrency tests**: hundreds of parallel reservation attempts against a 100-unit pool, followed by SQL
  assertions that the inventory invariant held.
- **Failure tests**: duplicate requests, duplicate and delayed payment callbacks, payment/expiry races and restarts.
- **Frontend tests**: Vitest and React Testing Library, plus Playwright for end-to-end flows.
- **Load tests**: k6, with results recorded only as actually measured.
- **CI**: GitHub Actions running backend and frontend checks (see below).

### Continuous integration

[`.github/workflows/ci.yml`](.github/workflows/ci.yml) runs on every push and pull request, as two independent jobs:

| Job | What it runs |
|---|---|
| **Backend CI** | Java 21 (Temurin), `./mvnw verify`: all unit tests, then the MySQL integration tests against a temporary MySQL 8.4 service container that contains only `tixrush_test_db` and a CI-only, least-privilege user (throwaway credentials, no real secrets) |
| **Frontend CI** | Node 22: `npm ci`, `npm run lint`, `npm run typecheck`, `npm test -- --run`, `npm run build` |

The checks mirror the local commands above. A green run in the repository's **Actions** tab is the final verification
of a change. *(Status: both jobs confirmed green on GitHub Actions, T012.)*

## API documentation

The API is versioned under `/api/v1` and uses JSON DTOs. Errors follow RFC 9457 Problem Details with a
machine-readable `code` (for example `SOLD_OUT`, `HOLD_EXPIRED`, `IDEMPOTENCY_CONFLICT`). The planned endpoint
outline is in `IMPLEMENTATION_PLAN.md` §5.1.

### Swagger UI (local development only)

Interactive OpenAPI documentation (springdoc-openapi 3.3.0) is **off by default**: without the setting below,
`/v3/api-docs` and Swagger UI are not available (`401` without a token, `404` with one). To switch it on locally,
start the backend with the **`api-docs`** profile, from the `backend` folder:

```powershell
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=api-docs"
```

Then open **http://localhost:8080/swagger-ui.html** in your browser (it redirects to `/swagger-ui/index.html`); the raw
OpenAPI 3 JSON is at http://localhost:8080/v3/api-docs. Only these documentation pages become public; every API
endpoint keeps its normal login and role rules. Never activate the `api-docs` profile in a deployed environment.

To call protected endpoints from Swagger UI:

1. Open **POST /api/v1/auth/login** → **Try it out**, enter your email and password, **Execute**, and copy the
   `accessToken` value from the response (without the quotes).
2. Click **Authorize** (top right), paste the token (without the word `Bearer`), click **Authorize**, then **Close**.
3. Operations with a lock icon now send `Authorization: Bearer <token>`. Registration and login have no lock: they
   need no token. The token is kept only in that browser tab (not stored); it expires after 60 minutes.

Implemented endpoints:

| Method and path | Access | Result |
|---|---|---|
| `POST /api/v1/auth/register` | Public | `201` `{id, email, displayName, role: "CUSTOMER", status: "ACTIVE", createdAt}`. `400 VALIDATION_FAILED` for invalid input (email format and at most 254 characters; password at least 8 characters and at most 72 **UTF-8 bytes**; display name at most 100 characters). `409 EMAIL_ALREADY_REGISTERED` if the email, ignoring case and surrounding spaces, is taken. The role is always `CUSTOMER`. |
| `POST /api/v1/auth/login` | Public | `200` `{accessToken, tokenType: "Bearer", expiresAt}`. Send the token as `Authorization: Bearer <accessToken>`; it is valid for 60 minutes and there is no refresh token. `401 INVALID_CREDENTIALS` (the same response for an unknown email and a wrong password), `403 ACCOUNT_SUSPENDED` (correct password, suspended account), `400 VALIDATION_FAILED` (missing fields). |
| `GET /api/v1/users/me` | Bearer token, any role | `200` `{id, email, displayName, role, status, createdAt}` of the **caller** (the token's user; no id can be passed). `404 NOT_FOUND` if the account no longer exists. |
| `PATCH /api/v1/admin/users/{id}/role` | Bearer token, role `ADMIN` | Body `{"role": "ORGANISER"}` or `{"role": "CUSTOMER"}` (organiser provisioning: organisers are promoted customers; there is no organiser sign-up). `200` with the user's profile (same fields as `/users/me`). `400 VALIDATION_FAILED` for any other value, **including `ADMIN`**; `403 ACCESS_DENIED` for your own account (an admin cannot demote themselves) or another admin's account; `404 NOT_FOUND` for an unknown id. |
| `GET /api/v1/admin/users` | Bearer token, role `ADMIN` | Paginated user list: `{content: [user profiles], page, size, totalElements, totalPages}`, ordered by id. Query parameters: `page` (0-based, default 0), `size` (1–100, default 20), `query` (text contained in the email or display name; case-insensitive; display names also ignore accents), `role` (`CUSTOMER`, `ORGANISER` or `ADMIN`). Invalid values → `400 VALIDATION_FAILED`. |
| `POST /api/v1/admin/users/{id}/suspend` | Bearer token, role `ADMIN` | No body. `200` with the user's profile (`status: SUSPENDED`; role and other data unchanged). Repeating it is harmless (`200`, nothing changes). `403 ACCESS_DENIED` for your own account or another admin; `404 NOT_FOUND` for an unknown id. A suspended user's login gets `403 ACCOUNT_SUSPENDED`. |
| `GET /api/v1/events` | Public (no token) | The public event catalogue: **published** events only (never drafts or cancelled events), oldest first: `{content, page, size, totalElements, totalPages, serverTime}`. Each event: `{id, title, description, venue, eventStartsAt, saleStartsAt, saleEndsAt, status, saleStatus, ticketCategories: [{id, name, price, perUserLimit, availableQuantity}]}`. `saleStatus` is derived when you ask: `UPCOMING` (sale not started), `ON_SALE`, `SOLD_OUT` (open, but no category has tickets left), `ENDED` (sale end reached). `availableQuantity` comes from the category's inventory pool. `serverTime` is the server's UTC time (for countdowns). Query parameters: `page` (default 0), `size` (1–100, default 20), optional `status` = `UPCOMING`, `ON_SALE`, `SOLD_OUT` or `ENDED` (anything else → `400 VALIDATION_FAILED`). Example: `Invoke-RestMethod "http://localhost:8080/api/v1/events?status=ON_SALE"`. |
| `GET /api/v1/events/{id}` | Public (no token) | One event in the same shape plus `serverTime`. A **cancelled** event is still shown (`status` and `saleStatus` `CANCELLED`, every `availableQuantity` 0). A draft or a missing event → `404 NOT_FOUND` (identical). |
| `GET /api/v1/flash-sales` | Public (no token) | The public flash-sale catalogue, with the same rules as the event catalogue: **published** flash sales only, oldest first: `{content, page, size, totalElements, totalPages, serverTime}`. Each flash sale: `{id, title, description, saleStartsAt, saleEndsAt, status, saleStatus, products: [{id, name, description, price, perUserLimit, availableQuantity}]}`. `saleStatus` and the `page`, `size` and `status` parameters work exactly as for `/api/v1/events`; `availableQuantity` comes from the product's inventory pool. Example: `Invoke-RestMethod "http://localhost:8080/api/v1/flash-sales?status=ON_SALE"`. |
| `GET /api/v1/flash-sales/{id}` | Public (no token) | One flash sale in the same shape plus `serverTime`. A **cancelled** flash sale is still shown (`status` and `saleStatus` `CANCELLED`, every `availableQuantity` 0). A draft or a missing flash sale → `404 NOT_FOUND` (identical). |
| `POST /api/v1/organiser/events` | Bearer token, role `ORGANISER` | Creates a **draft** event owned by the caller. Body `{title, description?, venue, eventStartsAt, saleStartsAt, saleEndsAt}`; times are ISO-8601 with a time zone, e.g. `2027-01-10T10:00:00Z` (stored and returned in UTC). `201` with the event (`status: DRAFT`) and a `Location` header. `400 VALIDATION_FAILED` for missing/too long fields or a time without zone (`errors[]` names the field); `400 INVALID_SALE_CONFIGURATION` if the sale does not end after it starts or the event does not start after the sale starts. Any `organiserId` or `status` in the body is ignored. |
| `GET /api/v1/organiser/events` | Bearer token, role `ORGANISER` | The caller's **own** events, oldest first: `{content, page, size, totalElements, totalPages}`; `page` (default 0), `size` (1–100, default 20). |
| `GET /api/v1/organiser/events/{id}` | Bearer token, role `ORGANISER` | `200` with the event and its `ticketCategories` (`[{id, name, price, sellableQuantity, perUserLimit}]`, oldest first, `[]` if none). `404 NOT_FOUND` if it does not exist **or belongs to another organiser** (the responses are identical). |
| `POST /api/v1/organiser/events/{id}/publish` | Bearer token, role `ORGANISER` | Publishes your **draft** event (no body). Needs at least one ticket category and a sale end in the future (a sale that has already started is fine). In one transaction the event becomes `PUBLISHED` and one `ACTIVE` inventory pool is created per ticket category (total = available = its sellable quantity). `200` with the event (`status: "PUBLISHED"`); from then on the event and its categories can no longer be edited. `404` if it does not exist or is not yours; `409 INVALID_STATE_TRANSITION` if it is not a draft; `400 INVALID_SALE_CONFIGURATION` if it has no category or its sale has ended. |
| `POST /api/v1/organiser/events/{id}/cancel` | Bearer token, role `ORGANISER` | Cancels your **draft or published** event (no body); allowed even if tickets were sold (no refunds; existing reservations and orders are not changed). For a published event, all its inventory pools become `CLOSED` in the same transaction (quantities unchanged), so nothing new can be held. `200` with the event (`status: "CANCELLED"`); `404` as above; `409 INVALID_STATE_TRANSITION` if already cancelled. |
| `POST /api/v1/organiser/events/{eventId}/ticket-categories` | Bearer token, role `ORGANISER` | Adds a ticket category to your **draft** event. Body `{name, price, sellableQuantity, perUserLimit}`, e.g. `{"name": "General", "price": 2500.00, "sellableQuantity": 100, "perUserLimit": 4}`. Price in LKR as an exact number, at least 0, at most 2 decimal places (more are rejected, never rounded); quantity and limit whole numbers ≥ 1; name at most 100 characters. `201` with the category. `400 VALIDATION_FAILED` for invalid values; `404` if the event is not yours; `409 DUPLICATE_TICKET_CATEGORY_NAME` if the event already has a category with that name (ignoring case); `409 INVALID_STATE_TRANSITION` if the event is no longer a draft. |
| `PUT /api/v1/organiser/events/{eventId}/ticket-categories/{categoryId}` | Bearer token, role `ORGANISER` | Replaces all four values (same body and rules). `200` with the category; `404` if the event is not yours or the category is not in that event; `409` as above. |
| `DELETE /api/v1/organiser/events/{eventId}/ticket-categories/{categoryId}` | Bearer token, role `ORGANISER` | `204`; `404` as above; `409 INVALID_STATE_TRANSITION` if the event is no longer a draft. |
| `PUT /api/v1/organiser/events/{id}` | Bearer token, role `ORGANISER` | Replaces all editable details (same body and rules as POST; an omitted description is removed). `200` with the updated event; `404` as above; `409 INVALID_STATE_TRANSITION` if the event is no longer a draft. |
| `POST /api/v1/organiser/flash-sales` | Bearer token, role `ORGANISER` | Creates a **draft** flash sale owned by the caller. Body `{title, description?, saleStartsAt, saleEndsAt}` (no venue or event start: the sale window is the schedule); times are ISO-8601 with a time zone, stored and returned in UTC. `201` with `{id, title, description, saleStartsAt, saleEndsAt, status: "DRAFT", createdAt, updatedAt}` and a `Location` header. `400 VALIDATION_FAILED` for missing/too long fields (title ≤ 200, description ≤ 5000) or a time without zone; `400 INVALID_SALE_CONFIGURATION` if the sale does not end after it starts. Any `organiserId` or `status` in the body is ignored. |
| `GET /api/v1/organiser/flash-sales` | Bearer token, role `ORGANISER` | The caller's **own** flash sales, oldest first: `{content, page, size, totalElements, totalPages}`; `page` (default 0), `size` (1–100, default 20). Items have no products. |
| `GET /api/v1/organiser/flash-sales/{id}` | Bearer token, role `ORGANISER` | `200` with the flash sale and its `products` (`[{id, name, description, price, sellableQuantity, perUserLimit}]`, oldest first, `[]` if none). `404 NOT_FOUND` if it does not exist **or belongs to another organiser** (identical responses). |
| `PUT /api/v1/organiser/flash-sales/{id}` | Bearer token, role `ORGANISER` | Replaces title, description and sale window (same body and rules as POST; an omitted description is removed). `200` with the flash sale; `404` as above; `409 INVALID_STATE_TRANSITION` if it is no longer a draft. |
| `DELETE /api/v1/organiser/flash-sales/{id}` | Bearer token, role `ORGANISER` | Deletes your **draft** flash sale and its products. `204`; `404` as above; `409 INVALID_STATE_TRANSITION` if it is no longer a draft. |
| `POST /api/v1/organiser/flash-sales/{id}/publish` | Bearer token, role `ORGANISER` | Publishes your **draft** flash sale (no body). Needs at least one product and a sale end in the future (a sale that has already started is fine). In one transaction the flash sale becomes `PUBLISHED` and one `ACTIVE` inventory pool is created per product (total = available = its sellable quantity). `200` with the flash sale (`status: "PUBLISHED"`); from then on the flash sale and its products can no longer be edited. `404` if it does not exist or is not yours; `409 INVALID_STATE_TRANSITION` if it is not a draft; `400 INVALID_SALE_CONFIGURATION` if it has no product or its sale has ended. |
| `POST /api/v1/organiser/flash-sales/{id}/cancel` | Bearer token, role `ORGANISER` | Cancels your **draft or published** flash sale (no body); allowed even if units were sold (no refunds; existing reservations and orders are not changed). For a published flash sale, all its product pools become `CLOSED` in the same transaction (quantities unchanged). `200` with the flash sale (`status: "CANCELLED"`); `404` as above; `409 INVALID_STATE_TRANSITION` if already cancelled. |
| `POST /api/v1/organiser/flash-sales/{flashSaleId}/products` | Bearer token, role `ORGANISER` | Adds a product to your **draft** flash sale. Body `{name, description?, price, sellableQuantity, perUserLimit}`, e.g. `{"name": "Tour Hoodie", "price": 999.99, "sellableQuantity": 50, "perUserLimit": 2}`. Same price/quantity/limit rules as ticket categories (exact LKR amount ≥ 0 with at most 2 decimal places, never rounded; whole numbers ≥ 1; a fractional number such as `1.5` → `400 INVALID_REQUEST`); name ≤ 100 characters and **may repeat** within a flash sale; description ≤ 5000. `201` with the product; `404` if the flash sale is not yours; `409 INVALID_STATE_TRANSITION` if it is no longer a draft. |
| `PUT /api/v1/organiser/flash-sales/{flashSaleId}/products/{productId}` | Bearer token, role `ORGANISER` | Replaces all values (same body and rules). `200` with the product; `404` if the flash sale is not yours or the product is not in that flash sale; `409` as above. |
| `DELETE /api/v1/organiser/flash-sales/{flashSaleId}/products/{productId}` | Bearer token, role `ORGANISER` | `204`; `404` as above; `409 INVALID_STATE_TRANSITION` if the flash sale is no longer a draft. |
| `POST /api/v1/admin/users/{id}/reactivate` | Bearer token, role `ADMIN` | No body. `200` with `status: ACTIVE`; the user can log in again. Repeating it is harmless. `403 ACCESS_DENIED` for your own account; `404 NOT_FOUND` for an unknown id. |
| Other `/api/v1/admin/**` | Bearer token, role `ADMIN` | No further endpoints yet. Any other role gets `403 ACCESS_DENIED`. |
| Other `/api/v1/organiser/**` | Bearer token, role `ORGANISER` | No further endpoints yet (the event, ticket-category and flash-sale endpoints above are the organiser API so far). Any other role, **including `ADMIN`**, gets `403 ACCESS_DENIED` on every organiser path. |
| Any other `/api/**` or `/actuator/info` | Bearer token | Requests without a valid token (missing, malformed, expired, wrongly signed) get `401 UNAUTHENTICATED` as a ProblemDetail. |

The role comes only from the signed token, which carries the role stored in the database at login time. After a
role change (for example a promotion to `ORGANISER`), the user must log in again to use the new role; tokens issued
before the change keep the old role until they expire (at most 60 minutes). Likewise, suspending a user blocks new
logins but does not invalidate tokens they already have: those stay valid until they expire. There is no token
revocation in v1.

## Roadmap and implementation status

| Phase | Focus | Status |
|---|---|---|
| P0 | Foundation: repository hygiene, database, configuration, Flyway, frontend shell | Done |
| P1 | Backend architecture, test infrastructure, error handling, CI | Done |
| P2 | Authentication and authorisation | Done: users table and persistence (T013) and the Spring Security baseline (T014: stateless, secure by default, CORS, 401/403 ProblemDetails, BCrypt password encoder) done; customer registration (T015) and login with JWT issuance and bearer-token validation (T016) done; role-based authorisation and `/users/me` (T017) done; first-admin bootstrap and admin role changes (T018) done; admin user listing, suspension and reactivation (T019) done; OpenAPI / Swagger UI for local development (T020) done. Phase complete |
| P3 | Events, ticket categories, flash sales, inventory pools | Done: events and ticket categories persistence (T021: tables with database constraints, entities, repositories; platform currency `LKR`) done; organiser event draft API (T022: create, list, view and edit own DRAFT events) done; ticket-category management (T023: add, edit and delete categories of own DRAFT events; event detail lists them) done; flash sales and sale products persistence (T024: organiser-owned flash sales and their products, tables with database constraints, entities, repositories) done; organiser flash-sale draft API (T025: create, list, view, edit and delete own DRAFT flash sales; add, edit and delete their products; detail lists them) done; inventory pool schema (T026: `inventory_pools` with the stock invariant enforced by MySQL CHECK constraints, internal pool-creation service; no endpoint) done; event publishing and cancellation (T027: publish creates one inventory pool per ticket category, cancel closes them, both atomically) done; flash-sale publishing and cancellation (T028: the same for sale products) done; public event catalogue (T029: `GET /api/v1/events` and `/api/v1/events/{id}` without login, derived sale status, live availability) done; public flash-sale catalogue (T030: `GET /api/v1/flash-sales` and `/api/v1/flash-sales/{id}`, the same rules for flash sales and their products) done. Phase complete |
| P4 | Atomic inventory allocation, reservations, limits, idempotency | Not started |
| P5 | Hold expiry, transactional outbox, notifications | Not started |
| P6 | Simulated payments, orders, tickets, failure scenarios | Not started |
| P7 | Waiting room, admission tokens, rate limiting | Not started |
| P8 | Customer frontend | Not started |
| P9 | Organiser and administrator interfaces | Not started |
| P10 | Security, observability, end-to-end tests | Not started |
| P11 | Load testing and portfolio evidence | Not started |
| P12 | Docker and deployment | Not started (intentionally deferred) |

Task-level detail and status are in [`IMPLEMENTATION_PLAN.md`](IMPLEMENTATION_PLAN.md).

## Security considerations

Security principles that apply from the first feature onwards:

- Passwords are hashed with Spring Security password encoders (BCrypt/Argon2).
- **In place since T014:** the API is secure by default. Only `GET /actuator/health`, `/api/v1/auth/**` and `GET`
  on the public catalogue paths are public; everything else needs a valid bearer token from
  `POST /api/v1/auth/login` (T016) and otherwise returns `401` (`code: UNAUTHENTICATED`). Since T017,
  `/api/v1/admin/**` requires role `ADMIN` and `/api/v1/organiser/**` role `ORGANISER`; other roles get `403`
  (`code: ACCESS_DENIED`).
  The backend is stateless (no session cookie), has no form login, HTTP Basic or
  generated default password, and only the origins in `CORS_ALLOWED_ORIGINS` may call it cross-origin. Details:
  [`docs/architecture.md`](docs/architecture.md) §6.
- Secrets come from environment variables or ignored local files. Only `*.example` files are committed.
- Authorisation, both role-level and ownership-level, is enforced on the backend. Hiding UI controls is not treated
  as security.
- Prices, roles, totals and ownership sent by the browser are never trusted.
- No real payment-card data is requested or stored. The payment provider is simulated.
- Rate limiting is planned for authentication, queue, reservation and checkout endpoints.
- Passwords, tokens and payment details are never written to logs.

## Limitations and out-of-scope features

- **Current state:** only scaffolding exists. There is no working ticketing functionality yet.
- **Out of scope for the first release:** real payment processing, refunds and chargebacks, assigned seating and
  seat maps, resale, native mobile apps, multi-region deployment, ML-based fraud or bot detection, and microservices.
- **Deferred on purpose:** Docker, Docker Compose and hosting come after the core application and its tests are
  stable. Development runs directly on Windows with a locally installed MySQL.
- Any performance numbers published later will describe a single development machine. They will not be a claim of
  production-scale capacity.

## Future improvements

- Docker Compose environment and a hosted demonstration deployment (phase P12).
- Redis-backed waiting room and rate limiting, if measurements justify it.
- OpenTelemetry tracing.
- Email notifications.
- Automated module-boundary verification (for example with Spring Modulith).
- Refunds and assigned seating, as separate future scope.
