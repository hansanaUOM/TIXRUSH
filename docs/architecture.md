# TixRush — Backend Architecture

> Describes the architecture **as implemented**, and marks clearly what later tasks will add. Decisions referenced as
> D-xx are in [`IMPLEMENTATION_PLAN.md`](../IMPLEMENTATION_PLAN.md) §3. Last updated: 2026-12-19 (T013).

## 1. Style: modular monolith

TixRush's backend is **one Spring Boot application** (Spring Boot 4.2.1, Java 21), deployed and run as a single
process. It is **not** a microservices system. Inside the application, code is divided into **business modules**: one
Java package per module under `com.tixrush.tixrush_backend` (D-01). All modules share one MySQL database. Each module
owns its tables, and other modules never read or write them directly.

Why a monolith: correct allocation of scarce inventory relies on short **local database transactions** (a hold
changes stock and inserts a reservation atomically). Splitting modules into services would turn that into a
distributed-consistency problem and add network failures and deployment overhead before the core invariant is proven.
Possible future extraction candidates are `admission`, `notification` and payment integration, but only with a
concrete reason (SRS §6.4–6.5).

### Current implementation state (T013)

| Exists now | Added by later tasks |
|---|---|
| The 11 module packages, each with a `package-info.java` stating its responsibility and boundary | Sub-packages (`api`, `application`, `domain`, `infrastructure`) when a module gets its first code |
| Shared kernel: UTC `Clock` bean, `tixrush.*` properties root, datasource password startup check, error model (`ErrorCode`, business exceptions, global ProblemDetail handler), correlation-ID filter and log correlation | Security (T014–T017), outbox (T043) |
| Flyway: comment-only baseline (`V1`) and the `users` table (`V2`, T013) | Further module tables (catalogue from T021) |
| `identity.domain`: `User` entity, `Role`, `UserStatus`, `EmailAddress` value type (+ JPA converter); `identity.infrastructure.UserRepository` (T013) | Identity `application` services and `api` (T015 onwards) |
| Actuator `health` and `info` endpoints | `/api/v1` business endpoints (first one in T015) |

No module has endpoints or application services yet; `identity` is the only module with persistence code.

## 2. Modules

| Module | Responsibility | Owns (planned tables, plan §4.1) | Boundary: does **not** |
|---|---|---|---|
| `shared` | Cross-cutting technical kernel: `Clock`, `tixrush.*` config root, startup checks, error model, correlation IDs; later page DTOs, outbox | `outbox_events` (T043) | contain business rules, or depend on any business module |
| `identity` | Users, registration, password hashing, login/JWT, roles, account status, admin bootstrap, user management | `users` | decide access to other modules' objects (owners enforce ownership) |
| `catalog` | Events + ticket categories, flash sales + sale products, draft → published → cancelled lifecycle, public browsing | `events`, `ticket_categories`, `flash_sales`, `sale_products` | change stock after publishing (asks `inventory` to create pools) |
| `inventory` | Authoritative stock counters and atomic hold / release / confirm conditional updates | `inventory_pools` | know about customers, reservations, payments or sale windows |
| `reservation` | Holds, reservation state machine, per-request and per-customer limits, idempotency, cancellation, expiry worker | `reservations`, `customer_pool_usage` | call the payment provider, or create orders/tickets |
| `payment` | Simulated provider, checkout, signed callbacks, timeouts, failed-payment policy | `payments`, `payment_callbacks` | call the provider inside a DB transaction, or store card data |
| `order` | Exactly one order per confirmed reservation, unique tickets, order/ticket read API | `orders`, `tickets` | decide payment success or stock availability |
| `admission` | Waiting room: queue join/status, batch admission, admission tokens | `queue_entries` | allocate stock or create reservations |
| `notification` | In-app notifications from outbox events, read/mark-read API | `notifications` | change business state, or roll back a business transaction when it fails |
| `audit` | Append-only log of sensitive actions; admin read API | `audit_logs` | decide, block or alter business actions |
| `admin` | Admin-only platform summaries composed from other modules' services | — (no tables) | hold business rules or query other modules' tables directly |

The authoritative wording of each responsibility is the module's `package-info.java`
(`backend/src/main/java/com/tixrush/tixrush_backend/<module>/package-info.java`).

## 3. Inside a module (D-03)

Each module grows these sub-packages only when it needs them:

| Sub-package | Contains | May depend on |
|---|---|---|
| `api` | REST controllers, request/response DTOs (Java records), input validation | own `application`; `shared` |
| `application` | Services: use cases, `@Transactional` boundaries (kept short), orchestration; the module's **public interface** for other modules | own `domain` and `infrastructure`; other modules' `application`; `shared` |
| `domain` | Entities, enums, state machines, business rules | `shared` only |
| `infrastructure` | Spring Data repositories, SQL, external adapters (e.g. simulated payment provider) | own `domain`; `shared` |

Rules:

- Request flow inside a module is `api → application → domain`, with `infrastructure` providing persistence.
- Controllers contain no business logic and never call repositories.
- JPA entities never leave the backend: the API exposes DTOs only (D-04).

Persistence conventions (established in T013, `identity`):

- Entities live in `domain` and carry their JPA mapping annotations; a JPA `AttributeConverter` for a domain value
  type (e.g. `EmailAddressConverter`) lives next to that type in `domain`, so `domain` never depends on
  `infrastructure`. Entities enforce their invariants in constructors/methods; the database enforces the same rules
  again with NOT NULL, UNIQUE and CHECK constraints (the database is the final authority, e.g. for uniqueness).
- Timestamps: the caller passes `Instant.now(clock)` from the injected UTC `Clock`; the entity truncates to
  microseconds (the precision of `DATETIME(6)`). Migrations give timestamp columns **no** `DEFAULT CURRENT_TIMESTAMP`
  (it would use the MySQL session time zone, which is not UTC on the local server).
- Text columns whose comparison semantics matter declare their collation explicitly in the migration instead of
  inheriting the schema default (e.g. `users.email` `utf8mb4_0900_as_ci`; enum-name columns `ascii_bin`).
- Exception translation: a unique-key violation (MySQL 1062) becomes `DuplicateKeyException` /
  `DataIntegrityViolationException`. A **CHECK** violation (MySQL 3819, SQLState `HY000`) is **not** classified as a
  data-integrity error by Spring's JDBC translation: `JdbcTemplate` throws `UncategorizedSQLException`. Code that must
  react to a specific CHECK violation should inspect the MySQL error code, or better, prevent it with a conditional
  update (D-13).

## 4. Dependencies between modules

**Allowed:** a module calls another module **only through that module's `application` services and their DTOs**.
Every module may use `shared`.

**Prohibited:**

- Using another module's repositories, entities, `domain` or `infrastructure` classes, or its tables (including
  joins in SQL).
- `shared` depending on any business module.
- Circular dependencies between modules.
- Business rules (reservation, inventory, pricing, authorisation) in the Next.js frontend. It only does thin
  session/proxy work.

**Intended dependency directions** (from the plan's tasks; created as the code arrives):

```mermaid
flowchart TD
    catalog --> inventory
    reservation --> inventory
    reservation --> catalog
    reservation --> admission
    payment --> reservation
    payment --> order
    admin --> identity
    admin --> catalog
    admin --> reservation
    admin --> payment
    admin --> order
    catalog -.-> audit
    identity -.-> audit
    notification -. "outbox events (via shared)" .-> shared
```

All modules also depend on `shared` (not drawn). Dotted arrows are lighter couplings: recording an audit entry, and
consuming events through the shared outbox instead of calling the publishing module. `inventory` is a leaf: it depends
only on `shared`. Changes to these directions must keep the graph acyclic and be recorded in the plan's decision log.

**Enforcement today:** code review against these rules (D-03). An automated check (Spring Modulith or ArchUnit) is an
optional later improvement (plan §2, "Could").

## 5. Shared kernel

Package `com.tixrush.tixrush_backend.shared`. It holds technical building blocks that every module needs, and no
business rules.

| Component | Class | Purpose |
|---|---|---|
| Clock | `shared.config.SharedKernelConfiguration#clock` | The application's single source of "now": `Clock.systemUTC()`. Code injects `Clock` and calls `Instant.now(clock)`, never `Instant.now()` or `new` clocks, so time is UTC (D-11) and tests can use `Clock.fixed(...)`. |
| Configuration root | `shared.config.TixrushProperties` | Immutable record bound from `tixrush.*`. Holds only cross-cutting settings (none yet). Module settings live in records inside their module under `tixrush.<module>.*` (D-25). |
| Datasource password check | `shared.config.DatasourceCredentialsCheck` (T004) | Fails startup with a clear message when `DB_PASSWORD` / `TEST_DB_PASSWORD` is missing, instead of a misleading MySQL "Access denied". |
| Error codes | `shared.error.ErrorCode` (T010) | Public, stable machine-readable codes, each with exactly one HTTP status (plan §5.1). |
| Business exceptions | `shared.error.BusinessException`, `NotFoundException`, `ConflictException` (T010) | Thrown by modules' application/domain code for expected failures; carry an `ErrorCode` and a safe client message. Modules never build HTTP error responses themselves. |
| Global error handler | `shared.api.GlobalExceptionHandler` (T010) | Converts every exception in Spring MVC handling into `application/problem+json` with `code` (validation: `errors[{field,message}]`); unexpected errors become a generic `INTERNAL_ERROR` and are logged server-side. |

| Correlation IDs | `shared.web.CorrelationIdFilter` (T011) | Every request gets an ID: a valid client `X-Correlation-Id` (`[A-Za-z0-9._-]{1,64}`, one header) or a new UUID. It is returned in the `X-Correlation-Id` response header and ProblemDetail `correlationId`, and put in MDC key `correlationId`, so log lines show `[correlationId=...]` (or a JSON field with `LOG_STRUCTURED_FORMAT`). MDC is request-thread scoped; async/scheduled work must propagate it deliberately. |

Planned additions: the transactional outbox (T043) and a `PageResponse` DTO (D-04).
Errors raised in servlet filters (Spring Security, T014) do not pass through the global handler and must write the
same ProblemDetail format themselves.

## 6. HTTP request flow

How a request will travel through the system once the planned tasks exist. Steps marked *(T0xx)* are not implemented
yet. Only Actuator's `/actuator/health` and `/actuator/info` exist today.

```mermaid
sequenceDiagram
    participant B as Browser
    participant N as Next.js (BFF)
    participant F as Servlet filters
    participant C as Module api (controller)
    participant S as Module application (service)
    participant D as MySQL

    B->>N: page request / form action
    N->>F: REST /api/v1/... + JWT bearer (T064)
    F->>F: correlation ID + MDC, JWT authentication + role check (T014-T017)
    F->>C: dispatched request
    C->>C: bind + validate DTO
    C->>S: call use case with validated input
    S->>D: short transaction: conditional UPDATEs + inserts
    D-->>S: affected rows / rows
    S-->>C: result DTO or business exception
    C-->>N: JSON, or ProblemDetail with code
    N-->>B: rendered page / UI update
```

1. The browser talks to the **Next.js** frontend. Next.js Server Components and thin Route Handlers call the backend
   over REST and attach the user's JWT (D-07, confirmed in T064). Next.js never talks to MySQL.
2. **Servlet filters** run first: the correlation-ID filter (assigns the ID, response header, MDC) and, from T014,
   Spring Security JWT authentication with role rules (D-06).
3. The owning module's **controller** binds the JSON body to a DTO and validates it (Bean Validation).
4. The **application service** applies business rules and object-ownership checks, and runs a **short transaction**.
   Stock and state changes are conditional updates whose affected-row count is checked (D-13). Slow external calls,
   such as the payment provider, happen outside transactions (D-16).
5. The response is a DTO as JSON. Any error becomes an RFC 9457 `ProblemDetail` with a machine-readable `code`; no
   stack traces or SQL are returned (D-05).

Background jobs (hold expiry, payment timeout, outbox publisher, admission batches) follow the same
`application → infrastructure → MySQL` path without the HTTP layers, claim work with conditional updates or
`SELECT … FOR UPDATE SKIP LOCKED`, and are idempotent (D-18).
