# CLAUDE.md — TixRush project instructions

TixRush ("Beat the rush. Secure your spot.") is a high-demand ticketing and flash-sale reservation platform built as a
software-engineering portfolio project. The core engineering goal is **correct allocation of scarce inventory under
concurrency**: no overselling, no duplicate reservations/orders, and no inconsistent reservation/payment states.
Correctness, tests and honest evidence matter more than visual polish.

## Imported instructions

The Next.js-generated agent rules live in `frontend/AGENTS.md` and are imported here (they apply to work inside
`frontend/` only):

@frontend/AGENTS.md

Note: the docs that file refers to are at `frontend/node_modules/next/dist/docs/`. This Next.js version (16.x) differs
from older training data (e.g. Middleware is now called **Proxy** / `proxy.ts`). Read the relevant bundled doc before
writing Next.js code. Do not edit `frontend/AGENTS.md` by hand — `next dev` regenerates it.

## Key documents

| Document | Purpose | When to read |
|---|---|---|
| `IMPLEMENTATION_PLAN.md` | Task roadmap, task IDs, status, acceptance criteria, architectural decisions, open questions. **Authoritative for what to build next.** | Every task: the requested task, its dependencies, and the decisions/conventions it touches |
| `docs/requirements-summary.md` | Condensed working reference of the SRS with original FR-xx/NFR-xx IDs, marking newer plan decisions and superseded items. | The sections relevant to the task |
| `docs/TixRush_Software_Requirements_Specification.pdf` | SRS v1.0 — **authoritative source of the original requirements**. Newer explicit decisions in the plan take precedence (e.g. Next.js instead of Vite + React Router). | **Only** when the summary is insufficient, the exact original wording matters, or a requirement must be verified directly — read just the relevant pages, not the whole PDF |
| `README.md` | Public setup/overview. Keep accurate. | When setup, commands or status change |

The summary is a convenience, not a replacement for the SRS. If the summary and the PDF disagree, the PDF wins for
original requirements; fix the summary and note it in its change log.

## Task workflow (mandatory)

1. Read this file (`CLAUDE.md`).
2. Read the requested task and its dependencies in `IMPLEMENTATION_PLAN.md` (plus relevant decisions/conventions).
   Identify the task ID (e.g. `T017`). If the prompt does not map to a task, say so and propose how it fits the plan
   before writing code.
3. Consult the relevant parts of `docs/requirements-summary.md` (use the FR/NFR IDs from the plan's traceability
   table). Open the SRS PDF only as described in **Key documents**.
4. Check the task's dependencies are COMPLETED. If not, stop and report.
5. Implement **only** that task. Never silently continue to the next task.
6. Meet the task's acceptance criteria and run its automated verification.
7. Update the task's status and notes in `IMPLEMENTATION_PLAN.md` (COMPLETED / BLOCKED / IN PROGRESS), and the
   decision log if a decision was made or changed. If a task introduces an environment variable, add it to the
   relevant `.env.example` file and the plan's §5.2 table.
8. If the plan needs to change (task too large, wrong order, new risk), explain why and update the plan explicitly —
   never deviate silently. If a task is too large for one session, propose subtasks before proceeding.
9. Finish with the report described in **Reporting after every task** below.

Status values: `NOT STARTED`, `IN PROGRESS`, `BLOCKED`, `COMPLETED`. A task is COMPLETED only when its acceptance
criteria are met and verified — never merely because files exist.

## Repository layout (actual)

```
TIXRUSH/
├── backend/    Spring Boot 4.2.1, Java 21, Maven wrapper; base package com.tixrush.tixrush_backend
├── frontend/   Next.js 16.5 (App Router, src/ dir, @/* alias), React 19, TypeScript, Tailwind CSS 4, ESLint 10
├── database/   Local DB bootstrap SQL scripts (not migrations). Flyway migrations live in backend/src/main/resources/db/migration
├── docs/       SRS and engineering docs
├── CLAUDE.md, IMPLEMENTATION_PLAN.md, README.md
```

## Commands (Windows 11, PowerShell)

Backend (run from `backend/`):
- Compile: `.\mvnw.cmd compile`
- Unit tests only (no MySQL): `.\mvnw.cmd test` (Surefire, `*Test`)
- Unit + MySQL integration tests: `.\mvnw.cmd verify` (Failsafe, `*IT` annotated with `@MySqlIntegrationTest`; needs
  MySQL and `TEST_DB_PASSWORD`). Test support lives in `src/test/java/.../testsupport/`.
- Run: `.\mvnw.cmd spring-boot:run` (needs MySQL running and `DB_PASSWORD` provided — see README)
- Run with Swagger UI (local only): `.\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=api-docs"` →
  http://localhost:8080/swagger-ui.html. The OpenAPI docs are off by default; the `api-docs` profile
  (`application-api-docs.properties`) is the only switch and must never be enabled in a deployment. New endpoints
  appear automatically; public operations are marked from `SecurityConfiguration`'s path constants.

Frontend (run from `frontend/`):
- Dev server: `npm run dev` (http://localhost:3000)
- Lint: `npm run lint`
- Build: `npm run build`
- Typecheck: `npm run typecheck`
- Unit/component tests: `npx vitest run` (single run; `npm test` watches in interactive terminals). Config:
  `vitest.config.mts`; tests are `src/**/*.test.{ts,tsx}`; `server-only` is aliased to a stub in tests only.

Give the user PowerShell-compatible commands (`$env:VAR = 'x'`, `Invoke-RestMethod`, `curl.exe`), never bash-only syntax,
and only when a graphical tool (Postman, MySQL Workbench, browser) is not easier (see **Manual verification
responsibility**).

## Architecture rules

- **Modular monolith** in one Spring Boot app. No microservices.
- Backend modules are packages under `com.tixrush.tixrush_backend`: `shared`, `identity`, `catalog`, `inventory`,
  `reservation`, `payment`, `order`, `admission`, `notification`, `audit`, `admin`. Each module owns its tables.
  Other modules call a module through its public service/API classes, not its repositories or entities.
  A table may have a database foreign key to another module's table (e.g. `events.organiser_id` → `users.id`), but
  the entity maps it as a plain id (`Long`), never a JPA association to the other module's entity (T021).
  Inside a module: `api` (controllers + DTOs), `application` (services, transactions), `domain` (entities, enums,
  rules), `infrastructure` (repositories, external adapters) — only create sub-packages that are needed.
- REST API under `/api/v1`, JSON, DTOs only (never expose JPA entities), errors as RFC 9457 `ProblemDetail` with a
  machine-readable `code` (e.g. `SOLD_OUT`, `HOLD_EXPIRED`) — see plan decision log.
- Business rules live in the Spring Boot backend. Next.js API routes/Route Handlers/Server Actions/Proxy may only do
  thin session/proxy work — never reservation, inventory, pricing or authorisation rules.
- Only the backend talks to MySQL. The frontend talks to the backend via REST.
- Frontend: Server Components by default; Client Components only for interactivity (countdowns, queue polling, forms).
  Shared UI in `src/components/`, feature code in `src/features/<feature>/`, API client/config in `src/lib/`.
  No React Router.
- Spring Boot 4 notes: starters are modular (e.g. `spring-boot-starter-webmvc`, `*-test` starters per technology);
  Flyway needs `spring-boot-starter-flyway` + `flyway-mysql`; Jackson 3 is the default. Verify starter names and APIs
  against Boot 4.2 documentation when adding dependencies rather than assuming Boot 3 conventions.

## Development rules

### Task boundaries
- Work only on the task explicitly requested in the current prompt. Do not start future tasks without permission.
- No unrelated refactors. No new dependencies or infrastructure without a clear, stated reason.
- Do not silently change established architectural decisions (see the plan's decision log).
- If a task is too large for one prompt, explain why and propose smaller subtasks before proceeding.

### Code quality
- Follow existing project conventions. Prefer simple, maintainable, well-structured code with meaningful names.
- Keep business logic out of controllers and UI components. Separate API contracts/DTOs, domain logic and persistence.
- Validate all input on the backend (Jakarta Bean Validation + domain checks). Handle errors explicitly.
- Never expose stack traces, internal exceptions, credentials or database details to clients.
- Avoid duplicated business logic, unnecessary abstractions and premature optimisation.

### Security
- Never commit secrets or credentials. Never hard-code passwords, signing keys or tokens (use env vars / ignored
  local files; commit only `*.example` files with placeholders).
- Never put secrets in `NEXT_PUBLIC_` variables (they are shipped to the browser).
- Hash passwords with Spring Security's password encoders (BCrypt/Argon2 via `DelegatingPasswordEncoder`).
- Enforce authorisation on the backend (role and object ownership), not by hiding UI controls.
- Never trust prices, roles, quantities, totals or ownership claims sent by the browser.
- Never store real payment-card data. Never log passwords, tokens, secrets or payment details.

### Database and transactions
- All schema changes via Flyway migrations (`V<n>__<description>.sql`). Never edit an applied migration; add a new
  one. Hibernate `ddl-auto` must stay `none`/`validate` — never `update`/`create`.
- MySQL (InnoDB) is authoritative for inventory, reservations, orders and payments. Redis (if ever added) is never the
  sole oversell protection.
- Inventory changes use **conditional atomic updates** (`... WHERE available_quantity >= :qty`) and check the affected
  row count. State transitions use conditional updates (`... WHERE status = :expected`). Back them with CHECK, FOREIGN
  KEY and UNIQUE constraints.
- Keep transactions short. Never call the payment provider (or any slow external call) inside a DB transaction.
- Money: `DECIMAL(12,2)` in MySQL, `BigDecimal` in Java, never floating point.
- Time: store UTC (`DATETIME(6)` + `Instant`), use an injected `java.time.Clock`, render in the user's local timezone.
- Background jobs must be idempotent and safe under retries, duplicate execution, concurrent instances and restarts
  (claim work with conditional updates or `SELECT ... FOR UPDATE SKIP LOCKED`).

### Migration safety (applied migrations are immutable)
- Before modifying an existing Flyway migration, check whether it has already been applied to **either**
  `tixrush_db` or `tixrush_test_db` (read-only: `SELECT version, checksum FROM flyway_schema_history`). The developer's
  backend applies migrations to `tixrush_db` whenever it starts, so a migration can be applied there mid-task.
- A migration applied to any database must never be edited, even if the other database has not applied it yet.
- If a schema correction is needed after a migration has been applied anywhere, create a new forward-only migration.
- Never modify Flyway history, run Flyway `repair` or any other migration-repair command, or drop tables to work
  around a checksum mismatch in either database without explicit user authorisation for that specific action.
- The existing database safety rules still apply: `tixrush_db` is never used for task verification or demo-data
  creation (use `tixrush_test_db`).

### Testing and verification
- Add automated tests appropriate to every task. Plan tests alongside implementation.
- Use real MySQL integration tests (`*IT`, local `tixrush_test_db`) when transaction, constraint or concurrency
  behaviour is the subject. Mocks are not a substitute for that.
- Run the relevant tests and quality checks after implementing. Never claim tests pass unless you ran them.
- Never remove, skip or weaken tests to make a task pass. Report skipped tests and verification limits honestly.

### Documentation
- Keep `README.md` accurate. Update docs when setup or decisions change.
- Never document planned features as implemented. Never claim deployment, performance or reliability results without
  recorded evidence. Never invent benchmark numbers, screenshots, badges, links or test counts.

### Git restrictions — very important
The user manages Git manually. You must **never** run `git commit`, `git push`, `git pull`, `git checkout`,
`git switch`, `git merge`, `git rebase`, `git reset`, `git stash`, `git init`, or any other Git command, and never
modify Git configuration, remotes, branches, hooks or the `.git` directory. Do not use Git commands at all (including
read-only ones) unless the user explicitly authorises a specific Git operation in the current prompt.
At the end of every task, provide a suggested conventional commit message for the user to run manually.

### Infrastructure deferral
- No Dockerfiles or Docker Compose until the plan's P12 tasks. No deployment/hosting unless explicitly requested.
- No Redis or RabbitMQ until the plan reaches a task that justifies it (see decision log).
- Keep the code deployment-ready: externalised config, no hard-coded hosts/credentials, documented env vars.

## Manual verification responsibility

### Classification (every task)

Classify manual verification as exactly one of:

- **ESSENTIAL** — the check genuinely needs the user: an action in their local environment, their own account or
  credentials, real application behaviour Claude cannot adequately observe, or something Claude cannot safely or
  reliably reproduce.
- **OPTIONAL** — useful but not needed for completion, because Claude can verify the behaviour independently.
- **NOT APPLICABLE** — the task has no meaningful manual verification.

A check is not ESSENTIAL merely because `IMPLEMENTATION_PLAN.md` lists it as a manual verification step.

### Claude verifies what it can

If Claude can perform a check without the user, Claude performs it instead of asking the user to repeat work, for
example: automated unit/integration tests; running the application against the test database (`tixrush_test_db`, never
`tixrush_db`) when appropriate; API requests against a locally started test instance; inspecting real HTTP status codes
and bodies; checking database state in the test database; startup, restart, configuration and error behaviour in a
controlled test environment.

Never claim a check was performed unless it was. Always distinguish **automated tests**, **Claude-performed
manual/API verification** and **user-performed verification**.

### Reporting OPTIONAL verification (performed by Claude)

1. Mark it **OPTIONAL** and explain why the user's participation is unnecessary.
2. Describe exactly what Claude did, step by step: environment, commands or tools, inputs, expected and observed
   results.
3. State the limitations of that verification.
4. Briefly explain how the user could reproduce an equivalent check with the easiest tools (prefer Postman and MySQL
   Workbench; no full procedure needed).

### OPTIONAL verification data retention

When Claude independently performs a verification classified as OPTIONAL, it is acceptable and preferred to leave the
test/demo records created during that verification in the database. Do not automatically delete those records after
verification. The purpose is to let the user inspect and understand the resulting application data.

In the final report, identify the records created, their IDs and relevant details, and explain how the user can inspect
them through the API or MySQL Workbench.

This does not authorise using the wrong database. Verify the active datasource and schema before inserting anything.
For this project, independently created verification/demo data must use `tixrush_test_db`, never `tixrush_db`, unless
the user explicitly authorises otherwise.

Do not delete existing user data or unrelated records merely to make a verification repeatable.

### Reporting ESSENTIAL verification (needs the user)

1. Mark it **ESSENTIAL**; do not call the task fully verified until the user reports the results.
2. Give exact, beginner-friendly instructions focused only on the outstanding checks: where each action is performed,
   the expected result, and what indicates failure.

### NOT APPLICABLE

Mark it **NOT APPLICABLE** and briefly explain why (and what evidence was used instead).

### Prefer graphical tools in user instructions

Minimise CMD/PowerShell in instructions for the user. Prefer **Postman** (requests, headers, JSON bodies, responses),
**MySQL Workbench** (database inspection and SQL) and the **browser**. Use a terminal command only when genuinely
necessary or substantially simpler, and then say exactly where to run it and what it does. Never expose passwords,
tokens, signing secrets or other credentials in screenshots, logs, documentation or reports.

## Reporting after every task

End every implementation prompt with this report:

1. **Task ID and title**
2. **Status** — COMPLETED, PARTIALLY COMPLETED or BLOCKED; explain anything incomplete.
3. **What was implemented** — functionality and important technical decisions.
4. **Files changed** — created / modified / deleted, each with a short explanation.
5. **Architecture and implementation notes** — decisions, dependencies, API contracts, migrations, anything that
   affects future work.
6. **Verification performed** — exact commands/tests run and their actual results; clearly list what was not verified.
7. **Manual verification** — the classification (ESSENTIAL / OPTIONAL / NOT APPLICABLE) and the content required
   for it by **Manual verification responsibility** above.
8. **Remaining issues and blockers** — limitations, assumptions, manual actions required from the user.
9. **Implementation plan update** — status/notes changed in `IMPLEMENTATION_PLAN.md`; the next eligible task and its
   prerequisites (do not start it).
10. **Suggested commit message** — conventional commit format; do not execute it.
11. **Recommended next prompt context** — what the next prompt should include: relevant files, APIs, classes,
    migrations, decisions, constraints, and anything that would cause duplicate work if omitted.

Never conceal a blocker. If blocked, explain the issue and the smallest action needed to unblock it.
