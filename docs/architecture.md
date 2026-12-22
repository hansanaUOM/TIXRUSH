# TixRush — Backend Architecture

> Describes the architecture **as implemented**, and marks clearly what later tasks will add. Decisions referenced as
> D-xx are in [`IMPLEMENTATION_PLAN.md`](../IMPLEMENTATION_PLAN.md) §3. Last updated: 2026-12-22 (T030).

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

### Current implementation state (T030)

| Exists now | Added by later tasks |
|---|---|
| The 11 module packages, each with a `package-info.java` stating its responsibility and boundary | Sub-packages (`api`, `application`, `domain`, `infrastructure`) when a module gets its first code |
| Shared kernel: UTC `Clock` bean, `tixrush.*` properties root with the platform currency (`tixrush.currency`, LKR; T021), datasource password startup check, error model (`ErrorCode`, business exceptions, global ProblemDetail handler), correlation-ID filter and log correlation, security baseline (stateless chain, CORS, 401/403 ProblemDetails, password encoder; T014), JWT signing/verification and bearer-token authentication (T016), `role` → `ROLE_*` mapping, URL role rules and the `CurrentUser` helper (T017) | Outbox (T043) |
| Flyway: comment-only baseline (`V1`), the `users` table (`V2`, T013), `events` and `ticket_categories` (`V3`, T021), `flash_sales` and `sale_products` (`V4`, T024), `inventory_pools` (`V5`, T026) | Later module tables (reservations T034, ...) |
| `identity`: `domain` (`User`, `Role`, `UserStatus`, `EmailAddress` + JPA converter; T013), `infrastructure` (`UserRepository`, `UserConstraintViolations`), `application` (`UserRegistrationService` T015; `LoginService`, `AccessTokenIssuer` T016; `UserProfileService` T017; `AdminBootstrapService`, `UserRoleService` T018; `UserManagementService` T019), `api` (`POST /api/v1/auth/register` T015, `POST /api/v1/auth/login` T016, `GET /api/v1/users/me` T017, `PATCH /api/v1/admin/users/{id}/role` and the startup `AdminBootstrapRunner` T018, `GET /api/v1/admin/users`, `POST /api/v1/admin/users/{id}/suspend` and `/reactivate` T019) | — (identity's v1 scope is complete) |
| `catalog`: `domain` (`Event`, `EventStatus`, `TicketCategory`; T021; `FlashSale`, `FlashSaleStatus`, `SaleProduct`; T024), `infrastructure` (`EventRepository`, `TicketCategoryRepository`; T021; `FlashSaleRepository`, `SaleProductRepository`; T024), `application` (`OrganiserEventService` T022, `OrganiserTicketCategoryService` T023, `OrganiserFlashSaleService`, `OrganiserSaleProductService` T025, `EventLifecycleService` T027, `FlashSaleLifecycleService` T028, `PublicEventCatalogueService` T029, `PublicFlashSaleCatalogueService` T030), `api` (organiser event draft API `/api/v1/organiser/events` T022, ticket categories `/api/v1/organiser/events/{eventId}/ticket-categories` T023, flash-sale draft API `/api/v1/organiser/flash-sales` with nested `/products` T025, event publish/cancel T027, flash-sale publish/cancel T028, public event catalogue `/api/v1/events` T029, public flash-sale catalogue `/api/v1/flash-sales` T030). See §8 | — (catalog's v1 scope is complete) |
| `inventory`: `domain` (`InventoryPool`, `InventorySourceType`, `InventoryPoolStatus`), `infrastructure` (`InventoryPoolRepository`), `application` (`InventoryService.createPool` T026, `InventoryService.closePools` T027, `NewInventoryPool`, `InventoryPoolDetails`, `InventoryPoolAlreadyExistsException`); internal only, no endpoint; called by event (T027) and flash-sale (T028) publish/cancel. See §10 | hold/release/confirm (T031) |
| Actuator `health` and `info` endpoints; registration (T015), login (T016), `/users/me` (T017), admin role change (T018), admin user listing/suspension/reactivation (T019); organiser events (T022), ticket categories (T023), flash sales and products (T025), event publish/cancel (T027), flash-sale publish/cancel (T028), public event catalogue (T029), public flash-sale catalogue (T030) | Reservations and the remaining `/api/v1` endpoints |

`identity`, `catalog` and `inventory` have code; all other modules are still package skeletons.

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
| `api` | REST controllers, request/response DTOs (Java records), input validation | own `application`; read-only use of own `domain` value types, enums and constants for validation and mapping (e.g. `EmailAddress`, `User.DISPLAY_NAME_MAX_LENGTH`; never entities' state changes or repositories); `shared` |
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

**Clarification (T021): foreign keys across modules.** A table may declare a database **foreign key** to another
module's table (e.g. `events.organiser_id` → `users.id`), because referential integrity is a database guarantee that
costs the owning module nothing. The referencing module's code still treats the value as a plain id: its entity maps
a `Long`, never a JPA association to the other module's entity, and it never queries or joins that table. Anything
more than "this id exists" (e.g. "this user is an organiser") is asked through the other module's `application`
service or taken from the authenticated token. Foreign keys across modules use no cascading actions.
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
only on `shared`. Changes to these directions must keep the graph acyclic and be recorded in the plan's decision log. One documented exception for reads (D-26, T029): a catalogue read model may read another module's table with read-only SQL when a filter must run in the database (§8.7, §8.8).

**Enforcement today:** code review against these rules (D-03). An automated check (Spring Modulith or ArchUnit) is an
optional later improvement (plan §2, "Could").

## 5. Shared kernel

Package `com.tixrush.tixrush_backend.shared`. It holds technical building blocks that every module needs, and no
business rules.

| Component | Class | Purpose |
|---|---|---|
| Clock | `shared.config.SharedKernelConfiguration#clock` | The application's single source of "now": `Clock.systemUTC()`. Code injects `Clock` and calls `Instant.now(clock)`, never `Instant.now()` or `new` clocks, so time is UTC (D-11) and tests can use `Clock.fixed(...)`. |
| Configuration root | `shared.config.TixrushProperties` | Immutable record bound from `tixrush.*`. Holds only cross-cutting settings: `currency` (`tixrush.currency`, a `java.util.Currency`, default `LKR`; T021, D-10). Module settings live in records inside their module under `tixrush.<module>.*` (D-25). |
| Datasource password check | `shared.config.DatasourceCredentialsCheck` (T004) | Fails startup with a clear message when `DB_PASSWORD` / `TEST_DB_PASSWORD` is missing, instead of a misleading MySQL "Access denied". |
| Error codes | `shared.error.ErrorCode` (T010) | Public, stable machine-readable codes, each with exactly one HTTP status (plan §5.1). |
| Business exceptions | `shared.error.BusinessException`, `NotFoundException`, `ConflictException` (T010) | Thrown by modules' application/domain code for expected failures; carry an `ErrorCode` and a safe client message. Modules never build HTTP error responses themselves. |
| Global error handler | `shared.api.GlobalExceptionHandler` (T010) | Converts every exception in Spring MVC handling into `application/problem+json` with `code` (validation: `errors[{field,message}]`); unexpected errors become a generic `INTERNAL_ERROR` and are logged server-side. |

| Unique-key violations | `shared.persistence.UniqueConstraintViolations` (T023) | Recognises a violation of one **named** unique key in a `DataIntegrityViolationException` (Hibernate UNIQUE kind + constraint name, or MySQL 1062 + key name), so a module maps exactly that conflict to a business error and nothing else. |
| Correlation IDs | `shared.web.CorrelationIdFilter` (T011) | Every request gets an ID: a valid client `X-Correlation-Id` (`[A-Za-z0-9._-]{1,64}`, one header) or a new UUID. It is returned in the `X-Correlation-Id` response header and ProblemDetail `correlationId`, and put in MDC key `correlationId`, so log lines show `[correlationId=...]` (or a JSON field with `LOG_STRUCTURED_FORMAT`). MDC is request-thread scoped; async/scheduled work must propagate it deliberately. |

| Security baseline | `shared.security.SecurityConfiguration`, `ProblemDetailSecurityHandler`, `CorsProperties`, `PasswordEncoderConfiguration` (T014), `JwtConfiguration`, `JwtProperties` (T016), `JwtRoleAuthoritiesConverter`, `CurrentUser` (T017) | Stateless filter chain, public-path and role rules, CORS, 401/403 ProblemDetails, the application's `PasswordEncoder`, JWT signing key/encoder/decoder, bearer-token authentication, role authorities and the current user id. See §6. |

`shared.api.PageResponse` (T019, D-04) is the response of every paginated endpoint: `{content, page, size, totalElements, totalPages}`; `page` is 0-based (default 0), `size` defaults to 20 and is limited to 1–100; out-of-range values get `400 VALIDATION_FAILED` (not clamped). Spring Data's `Page` is never serialised.

Planned additions: the transactional outbox (T043).

## 6. Security baseline (T014), bearer tokens (T016), roles (T017) and API docs (T020)

One stateless `SecurityFilterChain` (`shared.security.SecurityConfiguration`) protects the whole backend.

- **Secure by default.** Public: `GET /actuator/health`; any method under `/api/v1/auth/**` (registration and login,
  T015/T016); `GET` only on `/api/v1/events`, `/api/v1/events/**`, `/api/v1/flash-sales`, `/api/v1/flash-sales/**`;
  and servlet ERROR dispatches, so an error raised while handling an already-authorised request is rendered rather
  than turned into a 401. **Everything else requires authentication**, including `/actuator/info`, other HTTP methods
  on the catalogue paths, and unknown paths (unauthenticated callers get 401, not 404).
- **Role rules (T017, plan §5.1),** every HTTP method, evaluated in this order before the public rules:
  - `/api/v1/admin/**` (including `/api/v1/admin` itself) → `ROLE_ADMIN` only;
  - `/api/v1/organiser/**` → `ROLE_ORGANISER` only. An admin is **not** an organiser: no project requirement gives
    admins organiser access, so there is no role hierarchy;
  - `/api/v1/users/me` → any authenticated user.

  The rules cover the whole namespaces, so an unmapped path inside them gives a wrong role `403` (not `404`), and
  a future endpoint there is protected without further configuration. Similar names (`/api/v1/administrators`)
  are outside the namespaces. No token → `401`; valid token but wrong role → `403 ACCESS_DENIED`.
- **Bearer JWT authentication (T016)** via Spring Security's OAuth2 Resource Server. The `Authorization: Bearer`
  header is verified by `JwtConfiguration`'s decoder:
  - **HS256 only**, so `alg: none` and other algorithms are rejected.
  - Signature checked with the `JWT_SECRET` key.
  - `exp` and `sub` required.
  - Expiry checked against the application's UTC `Clock`, with Spring's default 60 s skew.

  A valid token authenticates the request as principal `sub`, the user id. Its authorities (T017) are Spring
  Security 7's factor marker `FACTOR_BEARER` (added by Spring's `JwtAuthenticationConverter`) plus **one** role
  authority from `JwtRoleAuthoritiesConverter`: `CUSTOMER`/`ORGANISER`/`ADMIN` → `ROLE_CUSTOMER`/`ROLE_ORGANISER`/
  `ROLE_ADMIN`. This is an allow-list of exact names, not a prefixing rule: a missing, non-string, lower-case,
  pre-prefixed or unknown `role` value gives no role authority (such a token reaches only authentication-only
  endpoints). `scope`/`scp` claims are ignored. The names repeat `identity.domain.Role` because `shared` must not
  depend on `identity`; a unit test keeps the two lists equal. The role is trusted only because the signature was
  verified; it is the database role at login time, so a role change takes effect at the next login.

  **Current user:** `shared.security.CurrentUser.id()` is the one place that reads the caller's id (the `sub` of an
  authenticated `JwtAuthenticationToken`). Without one, or with a `sub` that is not a positive number, it throws
  `AuthenticationCredentialsNotFoundException`, which the security chain answers with the usual 401.

  Missing, malformed, expired, tampered or wrongly signed tokens all get the **same** `401 UNAUTHENTICATED`
  ProblemDetail. `ProblemDetailSecurityHandler` is installed on the resource server too; otherwise Spring's
  `BearerTokenAuthenticationEntryPoint` would answer with an empty body, which a negative test confirmed.

  Tokens are read from the header only (never query or form parameters), and are **ignored on `/api/v1/auth/**`**,
  so a stale token can never block registration or login.

  `JWT_SECRET` must be base64 of at least 32 random bytes, validated at startup with a safe message. Encoder,
  decoder and key live in `shared.security` because the chain and `identity` both need them.
- **Stateless:** `SessionCreationPolicy.STATELESS`, request cache disabled, no session cookie.
- **CSRF disabled, deliberately.** CSRF abuses credentials the browser attaches automatically (session cookies,
  HTTP Basic). This API accepts only an explicit `Authorization: Bearer` header, which a cross-site page cannot make
  the browser send, and it issues no cookies. If the API ever accepted cookie authentication directly, CSRF
  protection would have to be re-enabled. The frontend's cookie (D-07) belongs to the Next.js server, which calls this
  API with a bearer header.
- **No Spring login of its own.** Form login, HTTP Basic and logout are disabled. Boot's
  `UserDetailsServiceAutoConfiguration` is excluded (`spring.autoconfigure.exclude`), because it would otherwise
  create an in-memory user and log a generated password. No default user or password exists.
- **401/403 as ProblemDetails, with dedicated handlers.** Spring Security rejects requests inside a servlet filter,
  before the `DispatcherServlet`, so `@RestControllerAdvice` never sees them. `ProblemDetailSecurityHandler`
  (`AuthenticationEntryPoint` + `AccessDeniedHandler`) therefore passes a `BusinessException(UNAUTHENTICATED |
  ACCESS_DENIED)` to Spring MVC's `HandlerExceptionResolver`, which runs `GlobalExceptionHandler`. That way the format
  is built in one place and is identical: same fields, `code`, and the `correlationId` of `CorrelationIdFilter`.
  Every 401 carries exactly one `WWW-Authenticate: Bearer`, added by `GlobalExceptionHandler` for any 401
  `BusinessException` (security 401s and the login's `INVALID_CREDENTIALS` alike). Detail texts are fixed and generic. `AccessDeniedException` /
  `AuthenticationException` raised *during* MVC handling (e.g. future method security) are rethrown by
  `GlobalExceptionHandler` so the security chain answers them, instead of becoming a 500.
- **Filter order.** `CorrelationIdFilter` (`HIGHEST_PRECEDENCE + 10`) runs before the security filter chain (Boot's
  default order -100), so the 401/403 already carry the request's correlation ID. No second ID is generated.
- **CORS** applies to `/api/**`, from `tixrush.cors.allowed-origins` ← `CORS_ALLOWED_ORIGINS` (default
  `http://localhost:3000`). Exact origins only: wildcards, paths and malformed values fail startup. No credentials.
  Methods `GET, HEAD, POST, PUT, PATCH, DELETE`. Request headers `Authorization, Content-Type, Accept,
  X-Correlation-Id, Idempotency-Key`. Exposed headers `X-Correlation-Id, Location`. Preflight max-age 1 h.
  Preflights are answered by the CORS filter before authentication. Requests from disallowed origins get a plain
  `403 Invalid CORS request` from Spring's CORS processor, not a ProblemDetail.
- **Passwords.** `PasswordEncoderConfiguration` provides a `DelegatingPasswordEncoder` with only the `bcrypt` id.
  Output is `{bcrypt}$2a$10$...`, always 68 characters, which fits `users.password_hash` VARCHAR(255). The factory
  method `PasswordEncoderFactories.createDelegatingPasswordEncoder()` was not used: it also accepts legacy ids such as
  `{noop}` (plain text) or `{MD5}` when matching. BCrypt rejects passwords over **72 bytes** (UTF-8), so registration
  must limit bytes, not just characters.

### 6.1 API documentation: OpenAPI and Swagger UI (T020)

**Library:** springdoc-openapi **3.3.0** (`springdoc-openapi-starter-webmvc-ui`; swagger-core 3.0, Swagger UI 5.36,
Jackson 3). Chosen from evidence, not assumption: springdoc's compatibility matrix maps Spring Boot 4.2.x to 3.2.1–3.3.x,
the 3.3.0 release notes say "Spring Boot 4.2.x line (built on Spring Boot 4.2.0)", and its parent POM is
`spring-boot-starter-parent` 4.2.0. Boot is not managed by springdoc here; the project stays on 4.2.1. The version is
pinned in `pom.xml` (`springdoc-openapi.version`).

**Off by default.** `application.properties` sets `springdoc.api-docs.enabled=false` and
`springdoc.swagger-ui.enabled=false`: springdoc registers no endpoints, and `SecurityConfiguration` adds no permit
rule. So `/v3/api-docs` and `/swagger-ui/**` fall under "authenticated" (`401` without a token, `404` with one). The
only switch is the Spring profile **`api-docs`** (`application-api-docs.properties`, local development only), which
turns both on. `SecurityConfiguration` reads the same property (`springdoc.api-docs.enabled`) and only then permits
**`GET`** on `/v3/api-docs`, `/v3/api-docs/**`, `/swagger-ui.html` and `/swagger-ui/**`. Nothing else becomes public;
`/api/**` keeps every rule.

**Document contents** (`shared.api.OpenApiConfiguration`, loaded only when enabled):
- `info`: "TixRush API", version `v1`, a short description including how to authenticate.
- One security scheme, `bearerAuth`: `type: http`, `scheme: bearer`, `bearerFormat: JWT`. It is the global default
  requirement, so Swagger UI's **Authorize** sends `Authorization: Bearer <token>` on protected operations.
- Operations that the filter chain makes public (`/api/v1/auth/**`, `GET` catalogue paths) get `security: []`. An
  `OpenApiCustomizer` matches them with the same `SecurityConfiguration` constants, so the docs cannot drift from the
  real rules.
- Only `/api/**` is documented (`springdoc.paths-to-match`); Actuator is not.

**Swagger UI settings:**
- Page title "TixRush API" (`document-title`).
- `persist-authorization=false`: the token stays in the tab's memory, not in `localStorage`.
- `validator-url=none`: the browser never sends the specification to the public swagger.io validator.

No secret is part of the document, and no endpoint was added or changed.

## 7. Identity: registration (T015) and login (T016)

`POST /api/v1/auth/register` (public under `/api/v1/auth/**`):

1. **`RegistrationController`** (`identity.api`) binds `RegisterRequest {email, password, displayName}` and validates it
   (`@Valid`). Surrounding whitespace is stripped from `email` and `displayName`; the password is used exactly as sent.
   Unknown JSON properties (e.g. `"role": "ADMIN"`) are not bound to anything.
   - `email`: `@NotBlank`, `@Email`, `@StorableEmailAddress` (at most 254 characters **after** `EmailAddress`
     normalisation, which lower-cases and can lengthen a string, e.g. `İ` → `i̇`).
   - `password`: `@NotBlank`, `@PasswordLength`: at least **8 characters** (Unicode code points) and at most
     **72 bytes in UTF-8**, BCrypt's input limit (`PasswordEncoderConfiguration.MAX_PASSWORD_BYTES`). The two limits
     are different units: 72 ASCII characters are 72 bytes, but 37 `é` (37 characters) are 74 bytes and are rejected.
     Never trimmed or truncated.
   - `displayName`: `@NotBlank`, at most 100 characters (`User.DISPLAY_NAME_MAX_LENGTH`).
   - Failures → `400 VALIDATION_FAILED` with `errors[{field,message}]`; the service is never called.
2. **`UserRegistrationService.registerCustomer`** (`identity.application`, one short `@Transactional`):
   `EmailAddress.of` → `PasswordEncoder.encode` (`{bcrypt}`, 68 chars) → `new User(..., Role.CUSTOMER,
   Instant.now(clock))` → `saveAndFlush`. The use case has **no role parameter**, so a client cannot choose a role.
3. **Duplicates are decided by MySQL only** (`uk_users_email`, case-insensitive on the normalised email). There is no
   "exists?" pre-check (racy). `UserConstraintViolations.isDuplicateEmail` inspects the
   `DataIntegrityViolationException`: Hibernate's `ConstraintViolationException` with kind `UNIQUE` and constraint
   name `users.uk_users_email` (fallback for plain JDBC: MySQL error 1062 whose message names that key). Only that
   case becomes `ConflictException(EMAIL_ALREADY_REGISTERED)` → `409`. A duplicate on another key is also MySQL 1062,
   so the error code alone is not used. Any other integrity failure is rethrown → generic `500 INTERNAL_ERROR`.
4. Response `201` `UserResponse {id, email, displayName, role, status, createdAt}`: no password, no hash, no
   `Location` header (there is no `/users/{id}` resource; the caller's own account is `/users/me`, T017).

Logging: the new user's id at INFO. Emails, passwords and hashes are never logged.
Known limitation: the 409 reveals whether an email is registered (account enumeration). It is accepted by the plan's
API contract; rate limiting of auth endpoints is planned separately (P7).

### 7.1 Login and token issuance (T016)

`POST /api/v1/auth/login` `{email, password}` (public; bearer tokens ignored on this path):

1. **`LoginController`** checks that both fields are present (`400 VALIDATION_FAILED` otherwise). There are
   deliberately no format or length rules: a malformed value simply cannot match an account.
2. **`LoginService`** (not `@Transactional`: one lookup, and the slow BCrypt check must not hold a DB connection):
   - `EmailAddress.of(raw)` → `UserRepository.findByEmail`. Normalisation is identical to registration.
   - `PasswordEncoder.matches`. Unknown email, malformed or over-long email, wrong password, and passwords over 72
     UTF-8 bytes (which BCrypt can't process) all give the same `401 INVALID_CREDENTIALS` with the same body.
   - For an unknown email, one BCrypt comparison against a dummy hash still runs, so response time doesn't reveal
     whether the email exists.
   - **Only after** a correct password is the status checked: `SUSPENDED` → `403 ACCOUNT_SUSPENDED`, no token. A
     suspended account with a wrong password gets the normal 401, which doesn't reveal the suspension.
3. **`AccessTokenIssuer`** signs an HS256 JWT with exactly the plan's claims:
   - `sub`: the user id.
   - `role`: the role **stored in the database**; the request has no role input.
   - `iat` / `exp`: from the injected `Clock`, in whole seconds; `exp = iat + tixrush.jwt.access-token-ttl`
     (default 60 min).

   No email, name or status goes in the token, which is only base64-encoded, not encrypted.
4. Response `200 {accessToken, tokenType: "Bearer", expiresAt}` with Spring Security's `Cache-Control: no-store`.
   There's no refresh token or logout (D-06): log in again after expiry.

**Logging:** only user ids, e.g. `Login succeeded, user id=…`. Emails, passwords, tokens and the secret are never
logged; `toString()` of the request, response, token and properties classes hides them.

**Known limitations:**
- A suspended user's existing tokens stay valid until they expire (≤ 60 min; T019 documents this).
- No rate limiting on login yet (P7).

### 7.2 Current user profile (T017)

`GET /api/v1/users/me` (any authenticated role):

1. **`CurrentUserController`** has no id parameter: the user is `CurrentUser.id()`, the verified token's `sub`. Query
   parameters or headers such as `id`, `userId` or `X-User-Id` are ignored, and there is no `/users/{id}` endpoint.
2. **`UserProfileService.getProfile(id)`** (read-only transaction) → `UserRepository.findById` → the same safe
   `RegisteredUser`/`UserResponse` as registration: `{id, email, displayName, role, status, createdAt}`. No password
   hash, `updatedAt` or token. `Cache-Control: no-store` from Spring Security.
3. An account deleted while its token is still valid → `404 NOT_FOUND` ("The user account was not found."), not a 500.

`role` and `status` come from the **database**, so they can differ from the token's `role` claim after a role change
until the next login. A suspended user's still-valid token can read its own profile (status `SUSPENDED`); see the
T016 limitation above. No profile update in v1 (FR-04 is a Should).

### 7.3 First administrator and organiser provisioning (T018)

**Admin bootstrap.** `identity.api.AdminBootstrapRunner` (an `ApplicationRunner`, so it runs once per startup after
Flyway) reads `tixrush.identity.admin-bootstrap.email`/`.password`, which `application.properties` fills from the
optional `ADMIN_BOOTSTRAP_EMAIL`/`ADMIN_BOOTSTRAP_PASSWORD`. It sits in `api` because, like a controller, it validates
external input: it applies `RegisterRequest`'s exact Bean Validation rules (email format and 254 characters after
normalisation; password 8+ characters and at most 72 UTF-8 bytes; email stripped, password used exactly as given).

| Configuration | Result |
|---|---|
| Neither set (or both blank) | Nothing happens; normal startup. |
| Only one set | Startup fails: "Admin bootstrap is only partially configured … Missing or blank: <variable>." |
| Invalid email or password | Startup fails, naming the variable and the rule, never the value. |
| Valid, an `ADMIN` account already exists | Nothing happens. Existing accounts are never modified (no email, password, role or status change), so restarts with the same, different or removed settings are no-ops. |
| Valid, no `ADMIN`, email unused | `AdminBootstrapService` creates one account: role `ADMIN`, status `ACTIVE`, display name `Administrator`, `{bcrypt}` hash from the application's `PasswordEncoder`. Logs id and email only. |
| Valid, no `ADMIN`, email belongs to a non-admin account | Startup fails ("… already belongs to an existing non-admin account …"). The account is not promoted and its password is not touched. |

The insert is one short transaction (`saveAndFlush`); hashing happens before it. **Concurrency:** check ("any admin?")
and insert are not atomic. Simultaneous starts with the *same* email still create one account: `uk_users_email`
admits one insert, and the loser finds an `ADMIN` with that email and treats bootstrap as done (tested with 6
concurrent calls). Simultaneous first starts with *different* emails could create two admins; no schema constraint
limits the number of admins, and v1 runs one backend instance, so none was added (it would need a migration).
The `test` profile blanks both settings, so a developer's `backend/.env` never creates accounts during tests.

**Role changes (Q-04).** Organisers are existing customer accounts promoted by an administrator; there is no organiser
self-registration. `PATCH /api/v1/admin/users/{id}/role` `{"role": "ORGANISER" | "CUSTOMER"}`:

1. `/api/v1/admin/**` admits only `ROLE_ADMIN` (T017): other roles `403`, no/invalid token `401`.
2. **`ChangeRoleRequest`** accepts exactly `CUSTOMER` or `ORGANISER` (`@Pattern` on a `String`, so `ADMIN`, unknown
   names or other spellings give `400 VALIDATION_FAILED` with `errors[{field: "role"}]`, not a JSON parse error).
   Other JSON properties (email, password, status, …) are not bound. Malformed JSON / non-numeric id → `400
   INVALID_REQUEST`.
3. **`UserRoleService.changeRole(CurrentUser.id(), id, role)`** (one transaction):
   - `ADMIN` is never assignable (also enforced here, `403`): the bootstrap is the only way to create an admin.
   - Own account → `403 ACCESS_DENIED` "Administrators cannot change their own role." (prevents self-lock-out).
   - Unknown id → `404 NOT_FOUND`.
   - Target is another `ADMIN` → `403 ACCESS_DENIED`: admins cannot be created through the API, so demoting one could
     not be undone through it.
   - Otherwise `User.changeRole` (sets role and `updatedAt`; same role = no change). Logged: target id, old and new
     role, admin id.
4. `200` with the target's `UserResponse` (same 6 safe fields as registration and `/users/me`).

**Tokens are not updated.** The `role` claim is written at login, so the changed user keeps their old role in
existing tokens until they expire (≤ 60 min) and must log in again for the new one. There is no revocation or
refresh (D-06). `/users/me` already shows the new database role.

### 7.4 Admin user management (T019)

All under `/api/v1/admin/users`, so only `ROLE_ADMIN` reaches them (other roles `403`, no/invalid token `401`).
`identity.api.AdminUserController` → `identity.application.UserManagementService`.

**`GET /api/v1/admin/users?page&size&query&role`** → `200` `PageResponse<UserResponse>` (the 6 safe fields; no hash).
- `page` ≥ 0 (default 0), `size` 1–100 (default 20); `query` at most 254 characters; `role` exactly `CUSTOMER`,
  `ORGANISER` or `ADMIN` (empty = all). Violations → `400 VALIDATION_FAILED` with `errors[].field` = the parameter;
  non-numeric `page`/`size` → `400 INVALID_REQUEST`.
- **Filtering and paging happen in MySQL** (`UserRepository.search`, a native query with `LIMIT/OFFSET` and a separate
  `COUNT(*)`), ordered by `id` (oldest first, stable across pages). Nothing is paginated in Java.
- **Search:** the stripped `query` must occur as a contiguous substring of the email **or** the display name. `%`,
  `_` and `!` are matched literally (escaped with `!`, the `LIKE ... ESCAPE` character). Case and accents follow the
  column collations: email `utf8mb4_0900_as_ci` (case-insensitive, accent-sensitive), display name
  `utf8mb4_0900_ai_ci` (case- and accent-insensitive, so `jose` finds "José"). `query` and `role` combine with AND.
- **No new index:** a leading-wildcard `LIKE` cannot use a B-tree index and `role` has three values, so an index would
  not help at this size; revisit with real data volumes (full scan of `users` per request).

**`POST /api/v1/admin/users/{id}/suspend`** and **`/reactivate`** (no body) → `200` `UserResponse`.
- `User.suspend(now)` / `reactivate(now)` change only `status` and `updatedAt`; role, email, password and name are
  kept; nothing is deleted. Repeating either is an idempotent `200` that changes nothing (not even `updated_at`).
- Own account → `403 ACCESS_DENIED` "Administrators cannot change the status of their own account." (both actions: a
  suspended admin's still-valid token must not undo its own suspension). Another `ADMIN` cannot be suspended →
  `403 ACCESS_DENIED` (admins are managed only by the bootstrap; otherwise two admins could suspend each other with
  still-valid tokens and lock the platform out). Reactivating an admin suspended outside the API is allowed. Unknown id
  → `404 NOT_FOUND`.
- **Row lock:** suspension, reactivation and role changes (T018) load the user with `findByIdForUpdate`
  (`SELECT ... FOR UPDATE`) in their transaction. Hibernate writes every column on update, so without the lock a
  concurrent role change and suspension of the same user could overwrite each other (tested: both changes persist).

**Effect on authentication.** A suspended user cannot log in (`403 ACCOUNT_SUSPENDED`, T016) until reactivated. Neither role changes nor suspensions revoke tokens that were already issued: they stay valid until they expire (60 minutes by default, D-06; no revocation in v1). A suspended user's existing token therefore keeps working (e.g. `/users/me` shows
`status: SUSPENDED`) until expiry; short TTL is the mitigation.

## 8. Catalog: events and ticket categories (T021)

T021 added the catalogue's persistence foundation (tables, entities, repositories; this section); T022 added the
organiser event draft API on top of it (§8.1), and T023 ticket-category management (§8.2). T024 added flash sales and
sale products with the same conventions (§8.3), and T025 their organiser draft API (§8.4).

```mermaid
erDiagram
    users ||--o{ events : "organiser_id (FK, no cascade)"
    events ||--o{ ticket_categories : "event_id (FK, no cascade)"
    events {
        BIGINT id PK
        BIGINT organiser_id FK
        VARCHAR200 title
        TEXT description "NULL"
        VARCHAR200 venue
        DATETIME6 event_starts_at
        DATETIME6 sale_starts_at
        DATETIME6 sale_ends_at "CHECK > sale_starts_at"
        VARCHAR20 status "DRAFT | PUBLISHED | CANCELLED"
    }
    ticket_categories {
        BIGINT id PK
        BIGINT event_id FK
        VARCHAR100 name "UNIQUE per event, case-insensitive"
        DECIMAL12_2 price "CHECK >= 0"
        INT sellable_quantity "CHECK > 0"
        INT per_user_limit "CHECK > 0"
    }
```

(Both tables also have `created_at`/`updated_at` `DATETIME(6)` UTC with `CHECK (updated_at >= created_at)`.)

**Migration** `V3__create_events_and_ticket_categories.sql` creates only these two tables; earlier migrations and the
`users` data are untouched. Every rule is enforced twice: by the entity (fast, clear `IllegalArgumentException` for
programming/validation errors) and by MySQL (`CHECK`, `UNIQUE`, `FOREIGN KEY`; the final authority, also for writes
that bypass Java).

| Rule | Entity | MySQL |
|---|---|---|
| Sale ends strictly after it starts (FR-09) | `Event` (constructor and `updateDraft`), compared at microsecond (stored) precision; `400 INVALID_SALE_CONFIGURATION` since T022 | `ck_events_sale_window` |
| Event starts strictly after the sale starts (T022) | `Event`, same precision and error code | — (application rule) |
| Status is one of the enum names | `EventStatus`; new events are always `DRAFT` | `ck_events_status` (`ascii_bin`) |
| Title, venue non-blank; description absent or non-blank (≤ 5000) | `Event` constructor | `ck_events_*_not_blank`, `ck_events_description_valid` |
| Organiser exists | positive `organiserId` | `fk_events_organiser` |
| Price ≥ 0, at most 2 decimal places, fits `DECIMAL(12,2)` | `TicketCategory` (rejects, never rounds) | `ck_ticket_categories_price_non_negative`; overflow error 1264 |
| Sellable quantity > 0, per-user limit > 0 | `TicketCategory` | `ck_ticket_categories_quantity_positive`, `ck_ticket_categories_limit_positive` |
| Name unique within an event | — (only the database can guarantee it, also under concurrency) | `uk_ticket_categories_event_name` (`utf8mb4_0900_as_ci`) |
| Name non-blank, no surrounding spaces | `TicketCategory` strips the name | `ck_ticket_categories_name_not_blank`, `ck_ticket_categories_name_trimmed` |

Design decisions:

- **Organiser by id (D-03).** `Event.organiserId` is a `Long`; the database foreign key guarantees the user exists
  (see §4, "foreign keys across modules"). Whether the user is an organiser, and whether they own the event, is checked
  by the T022 application service from the authenticated token; `EventRepository.findByIdAndOrganiserId` puts
  ownership into the query so another organiser's event looks exactly like a missing one (404).
- **Category → event** is a lazy `@ManyToOne` inside the module (unidirectional; `Event` has no collection, so loading
  an event never loads categories implicitly). `TicketCategoryRepository.findByEventIdOrderByIdAsc` lists them.
- **Category names** are compared case-insensitively but accent-sensitively (`utf8mb4_0900_as_ci`): "VIP" and "vip"
  collide, "Cafe" and "Café" do not. The entity strips surrounding whitespace and a CHECK forbids stored padding, so
  `" VIP "` cannot bypass the unique key (0900 collations are `NO PAD`). The same name may be used by different events.
- **Money.** `price` is `DECIMAL(12,2)` / `BigDecimal`, kept at scale 2 in memory so it equals the stored value. MySQL
  *rounds* a value with extra decimals (a note, not an error), so the entity rejects such values instead: money is
  never rounded silently. The currency is not a column: the whole platform uses one configured currency,
  `tixrush.currency` (default `LKR`, Q-02/D-10, `shared.config.TixrushProperties`). An unknown code, or a currency
  whose minor unit has more than two decimal places, fails startup. Changing it never converts stored amounts.
- **Sellable quantity is not stock.** It is the quantity the organiser configures while the event is a draft. Stock
  (available/held/sold) lives in the `inventory` module's pools, created from these quantities when the event is
  published (T026/T027); catalog never changes stock afterwards.
- **Mutators arrive with their rules.** `Event.updateDraft` (T022) replaces the editable details of a DRAFT event;
  `TicketCategory.update` (T023) replaces a category's values; both, and category creation, go through
  `Event.requireDraft()`. The publish/cancel transitions come with T027 (conditional `WHERE status = ...` updates).
- **Exceptions.** Duplicate names and foreign-key failures surface as `DataIntegrityViolationException` (MySQL 1062,
  1452/1451); CHECK violations (3819) do not (see §3). T021 adds no exception mapping; T022/T023 map exactly the
  `uk_ticket_categories_event_name` violation to `409`, not every integrity failure.

Tests: `EventTest`, `TicketCategoryTest` (entity rules), `EventRepositoryIT`, `TicketCategoryRepositoryIT` (every
constraint with plain SQL that bypasses Java, plus concurrent duplicate-name inserts), `CatalogSchemaIT` (Flyway
history, Hibernate validation, keys, indexes, CHECKs, collations, currency) against `tixrush_test_db`, and
`CatalogMigrationScriptTest` (V3 only creates the two tables).

### 8.1 Organiser event draft API (T022)

`catalog.api.OrganiserEventController` → `catalog.application.OrganiserEventService` → `Event` /
`EventRepository`. Only `ROLE_ORGANISER` gets past the existing URL rule on `/api/v1/organiser/**` (customers and
admins: `403`; no or invalid token: `401`).

| Endpoint | Result |
|---|---|
| `POST /api/v1/organiser/events` | `201`, `Location: /api/v1/organiser/events/{id}`, new event with `status: DRAFT` |
| `GET /api/v1/organiser/events?page&size` | `200` `PageResponse` of the caller's events, oldest first, paginated by MySQL |
| `GET /api/v1/organiser/events/{id}` | `200` with `ticketCategories` (since T023, §8.2), or `404` if missing **or another organiser's** |
| `PUT /api/v1/organiser/events/{id}` | `200` with the replaced details; `404` as above; `409 INVALID_STATE_TRANSITION` if not DRAFT |

Body of POST and PUT (`EventRequest`): `title`, `description` (optional), `venue`, `eventStartsAt`, `saleStartsAt`,
`saleEndsAt`. Response (`OrganiserEventResponse`): those fields plus `id`, `status`, `createdAt`, `updatedAt`.

**Ownership.** The organiser is always `CurrentUser.id()` from the verified token. `organiserId`, `status` or `id` in
a body are not bound to anything. Every lookup includes the organiser in the query (`findByIdAndOrganiserId`,
`findByIdAndOrganiserIdForUpdate`), so another organiser's event is indistinguishable from a missing one: the same
`404 NOT_FOUND` body ("Event not found."), on GET and PUT, whatever that event's status (ownership is checked before
the DRAFT rule, so a `409` cannot leak existence either).

**Validation in three layers, each rule in exactly one place:**

1. *Shape* (request DTO, Bean Validation) → `400 VALIDATION_FAILED` with `errors[{field, message}]`: required fields;
   title and venue trimmed, non-blank, ≤ 200; description ≤ 5000 (blank = none); times must satisfy
   `catalog.api.ApiTimestamp`, an ISO-8601 date-time **with** an offset (`Z` or `±hh:mm`), converted to UTC, inside
   the range MySQL `DATETIME` can store (1970–9999). Times are bound as strings and checked there because Jackson's
   `Instant` binding would silently accept epoch numbers and report bad values without the field name. The DTO limits
   are the entity's constants, so the entity's own `IllegalArgumentException` checks cannot be reached through the API.
2. *Business rules* (`Event`, constructor and `updateDraft`) → `400 INVALID_SALE_CONFIGURATION`: sale end strictly
   after sale start; event start strictly after sale start; both at microsecond precision. Drafts may lie in the past:
   "the sale window must end in the future" is a publish rule (T027).
3. *Lifecycle* (`Event.updateDraft`) → `409 INVALID_STATE_TRANSITION` for PUBLISHED or CANCELLED events.

`ErrorCode.INVALID_SALE_CONFIGURATION` was refined from 422 to **400** in T022 (plan §5.1).

**Transactions and locking.** Each operation is one short transaction with "now" from the injected `Clock`. PUT loads
the event with `SELECT ... FOR UPDATE` (owner-scoped). Hibernate writes all columns on update, so without the lock an
edit that read DRAFT could write `status = 'DRAFT'` back over a concurrent publish/cancel (T027) — a lost update.
With it, a concurrent conditional status change waits for the edit and then applies (`EventRepositoryIT`). A rejected
edit changes nothing (the entity validates everything before assigning).

Tests: `OrganiserEventControllerTest` (MVC slice behind the real security chain with signed tokens; mocked service),
`OrganiserEventServiceTest` (mocked repository, fixed clock), `EventTest`, and `OrganiserEventApiIT` against MySQL with
real registration, login and tokens.

### 8.2 Ticket category management (T023)

`catalog.api.OrganiserTicketCategoryController` → `catalog.application.OrganiserTicketCategoryService` →
`Event` / `TicketCategory` / both repositories. Organisers only (same URL rule as §8.1).

| Endpoint | Result |
|---|---|
| `POST /api/v1/organiser/events/{eventId}/ticket-categories` | `201` `{id, name, price, sellableQuantity, perUserLimit}` |
| `PUT /api/v1/organiser/events/{eventId}/ticket-categories/{categoryId}` | `200`, all four values replaced |
| `DELETE /api/v1/organiser/events/{eventId}/ticket-categories/{categoryId}` | `204` |
| `GET /api/v1/organiser/events/{id}` (§8.1) | event fields + `ticketCategories`, ascending id, `[]` when none |

Categories have no GET of their own (hence no `Location` header): they are read through the event detail, loaded with
two queries (event, then `findByEventIdOrderByIdAsc`). The paginated event list does not include categories.

**Validation** (`TicketCategoryRequest`, limits identical to `TicketCategory` and the columns, `400 VALIDATION_FAILED`
per field): `name` trimmed, required, ≤ 100; `price` bound to `BigDecimal` (never floating point), ≥ 0, at most 10
integer digits and 2 decimals — extra decimals are rejected, never rounded (`10.500` equals `10.50` exactly and is
accepted; `10.505` is not); `sellableQuantity` and `perUserLimit` 1–2147483647 (bound as `Long`, so an overflow is a
field error). Prices are returned as exact JSON numbers with two decimals (`2500.00`). Since T023 the application sets
`spring.jackson.deserialization.accept-float-as-int=false`: a fractional number for an integer field (`1.5`) is a
`400 INVALID_REQUEST` instead of being silently truncated by Jackson.

**Ownership and 404s.** The organiser is `CurrentUser.id()`. Creating on a missing or another organiser's event →
`404` "Event not found." (as §8.1). Updating/deleting → one identical `404` "Ticket category not found." whether the
event is missing or foreign, or the category is missing or belongs to another event: the category is looked up with
`findByIdAndEventId` only after the caller's own event was found, so another organiser's category is never touched or
revealed. Existence is checked before the draft rule, so a `409` never concerns someone else's resource.

**Duplicate names.** The unique key `uk_ticket_categories_event_name` (case-insensitive, accent-sensitive; §8) is the
only check — there is no "does it exist?" pre-check. The service flushes inside the method and maps exactly that key's
violation (recognised by `shared.persistence.UniqueConstraintViolations`: Hibernate's UNIQUE kind + constraint name, or
MySQL 1062 + key name for plain JDBC) to `409 DUPLICATE_TICKET_CATEGORY_NAME`; any other integrity failure is rethrown
and stays a generic 500. Renaming a category to another case of its own name is allowed.

**Draft-only and parent-event locking.** Every create, update and delete:

1. locks the caller's event row with `EventRepository.findByIdAndOrganiserIdForUpdate` (the same owner-scoped
   `SELECT ... FOR UPDATE` as the T022 event edit) and holds it until commit;
2. (update/delete) loads the category within that event;
3. checks `Event.requireDraft()` → `409 INVALID_STATE_TRANSITION` (called by the `TicketCategory` constructor and
   `update`, and by the service before a delete);
4. writes and flushes.

Because the status is checked while the row lock is held, it cannot change before the category change commits. A
publish or cancel (T027) must change the status on the same row (a conditional update or the same lock), so it either
waits for the category transaction — and then publishes with the categories as committed — or it commits first, and
the waiting category transaction then reads `PUBLISHED` and is rejected. Category mutations of one event are serialised
by the same lock (so, e.g., concurrent duplicate names reach the unique key one after the other).
`TicketCategoryConcurrencyIT` proves both orders deterministically: it holds the event lock in a "publish" transaction,
waits until MySQL shows the category mutation's `SELECT ... FOR UPDATE` blocked, then commits the status change; the
mutation fails with `409` and nothing changes.

Tests: `OrganiserTicketCategoryControllerTest` (slice), `OrganiserTicketCategoryServiceTest`,
`UniqueConstraintViolationsTest`, `TicketCategoryTest`, and against MySQL `OrganiserTicketCategoryApiIT` and
`TicketCategoryConcurrencyIT`.

### 8.3 Flash sales and sale products (T024)

T024 added the persistence for flash sales, the second kind of sale in `catalog` (Q-05: owned by organisers, like
events). Migration `V4__create_flash_sales_and_sale_products.sql` creates only these two tables, with the same
conventions as V3; the organiser API is §8.4 (T025) and publish/cancel follows in T028.

```mermaid
erDiagram
    users ||--o{ flash_sales : "organiser_id (FK, no cascade)"
    flash_sales ||--o{ sale_products : "flash_sale_id (FK, no cascade)"
    flash_sales {
        BIGINT id PK
        BIGINT organiser_id FK
        VARCHAR200 title
        TEXT description "NULL"
        DATETIME6 sale_starts_at
        DATETIME6 sale_ends_at "CHECK > sale_starts_at"
        VARCHAR20 status "DRAFT | PUBLISHED | CANCELLED"
    }
    sale_products {
        BIGINT id PK
        BIGINT flash_sale_id FK
        VARCHAR100 name "not unique"
        TEXT description "NULL"
        DECIMAL12_2 price "CHECK >= 0"
        INT sellable_quantity "CHECK > 0"
        INT per_user_limit "CHECK > 0"
    }
```

(Both tables also have `created_at`/`updated_at` `DATETIME(6)` UTC with `CHECK (updated_at >= created_at)`.)

| Rule | Entity | MySQL |
|---|---|---|
| Sale ends strictly after it starts (FR-09) | `FlashSale`, microsecond precision; `BusinessException` `INVALID_SALE_CONFIGURATION` with the same detail as events (`CatalogRules.requireSaleWindow`, shared with `Event`) | `ck_flash_sales_sale_window` |
| Status is one of the enum names | `FlashSaleStatus`; new flash sales are always `DRAFT` | `ck_flash_sales_status` (binary-exact, see below) |
| Title non-blank (≤ 200); description absent or non-blank (≤ 5000) | `FlashSale` | `ck_flash_sales_title_not_blank`, `ck_flash_sales_description_valid` |
| Organiser exists | positive `organiserId` (id only, D-03) | `fk_flash_sales_organiser` |
| Product belongs to an existing flash sale; created only while it is a draft | `SaleProduct` (lazy `@ManyToOne`; `FlashSale.requireDraft()` → `409`) | `fk_sale_products_flash_sale` |
| Price ≥ 0, at most 2 meaningful decimal places, fits `DECIMAL(12,2)` | `SaleProduct` (rejects, never rounds; `CatalogRules.requirePrice`, shared with `TicketCategory`) | `ck_sale_products_price_non_negative`; overflow error 1264 |
| Sellable quantity > 0, per-user limit > 0 | `SaleProduct` | `ck_sale_products_quantity_positive`, `ck_sale_products_limit_positive` |
| Name non-blank (≤ 100), no surrounding spaces; description absent or non-blank (≤ 5000) | `SaleProduct` strips the name | `ck_sale_products_name_not_blank`, `ck_sale_products_name_trimmed`, `ck_sale_products_description_valid` |

Design decisions:

- **Same model as events.** Ownership by id (`FlashSaleRepository.findByIdAndOrganiserId`, so another organiser's
  flash sale looks missing), the owner-scoped row lock `findByIdAndOrganiserIdForUpdate` for T025's edits and product
  mutations and T028's lifecycle changes, deterministic paging (`findByOrganiserIdOrderByIdAsc`), unidirectional lazy
  product → flash sale association (`SaleProductRepository.findByFlashSaleIdOrderByIdAsc`, `findByIdAndFlashSaleId`).
  A flash sale has no venue or event start: its sale window is its whole schedule.
- **Product names are not unique** within a flash sale. The SRS lists only "product details" and asks for unique
  constraints "where appropriate"; products may share a name and differ by description (variants), and are identified
  by id. The column still uses `utf8mb4_0900_as_ci` like ticket-category names, so a unique key could be added later
  by a new migration without changing the column. Ticket categories keep their unique name per event (T021).
- **Binary-exact status CHECK.** `ascii_bin` is a PAD SPACE collation: a plain `status IN ('DRAFT', ...)` also accepts
  `'DRAFT '`, which Hibernate could not map back to the enum. `ck_flash_sales_status` therefore compares
  `CAST(status AS BINARY)`. V3's `ck_events_status` has the same gap; it is applied and left unchanged (only the
  application writes status values).
- **Mutators arrive with their tasks.** T024 added only the draft guard; T025 added `FlashSale.updateDraft` and
  `SaleProduct.update` (§8.4); publish/cancel arrive with T028. The sellable quantity is draft configuration, not
  stock; inventory pools are created on publish (T026/T028).

Tests: `FlashSaleTest`, `SaleProductTest` (entity rules), `FlashSaleRepositoryIT`, `SaleProductRepositoryIT` (every
constraint with plain SQL that bypasses Java, FK failures, the row lock, coexistence with events/categories),
`CatalogSchemaIT` (Flyway V1–V4, Hibernate validation of all four entities, keys, indexes, CHECKs, column definitions
identical to the matching event/category columns) and `CatalogMigrationScriptTest` (V4 only creates its two tables).

### 8.4 Organiser flash-sale draft API (T025)

The flash-sale counterpart of §8.1 and §8.2, built from the same pieces: `catalog.api.OrganiserFlashSaleController` →
`catalog.application.OrganiserFlashSaleService`, and `OrganiserSaleProductController` → `OrganiserSaleProductService`,
both over `FlashSale` / `SaleProduct` and their repositories. Organisers only (the `/api/v1/organiser/**` rule).

| Endpoint | Result |
|---|---|
| `POST /api/v1/organiser/flash-sales` | `201` + `Location`, `{id, title, description, saleStartsAt, saleEndsAt, status: DRAFT, createdAt, updatedAt}` |
| `GET /api/v1/organiser/flash-sales?page&size` | `PageResponse` of the caller's own flash sales, ascending id, database pagination; no products |
| `GET /api/v1/organiser/flash-sales/{id}` | the fields above + `products` (ascending id, `[]` when none); two queries, no N+1 |
| `PUT /api/v1/organiser/flash-sales/{id}` | `200`, title, description and sale window replaced (`FlashSale.updateDraft`) |
| `DELETE /api/v1/organiser/flash-sales/{id}` | `204`; the draft's products are removed first with one bulk `DELETE` (`SaleProductRepository.deleteByFlashSaleId`; the FK has no cascade), then the flash sale |
| `POST /api/v1/organiser/flash-sales/{flashSaleId}/products` | `201` `{id, name, description, price, sellableQuantity, perUserLimit}` (no `Location`: read through the detail) |
| `PUT .../products/{productId}` | `200`, all values replaced (`SaleProduct.update`) |
| `DELETE .../products/{productId}` | `204` |

**Validation** reuses the T022/T023 conventions rather than new validators: `FlashSaleRequest` is `EventRequest` without
venue and event start (title trimmed ≤ 200, optional description ≤ 5000 with blank → none, `ApiTimestamp` times →
UTC); `SaleProductRequest` is `TicketCategoryRequest` plus an optional description (≤ 5000). Both price requests share
the package-private `PriceInput` normalisation (`10.500` → `10.50`, `10.505` stays and fails `@Digits`), so ticket
categories and products accept exactly the same prices. The sale-window rule is not repeated in the API: it is
`CatalogRules.requireSaleWindow`, reached through `FlashSale`, and yields the same `400 INVALID_SALE_CONFIGURATION`
detail as events. Product names may repeat (T024 decision; no duplicate check, no unique key).

**Ownership and 404s.** As §8.1/§8.2: the organiser is `CurrentUser.id()`; a missing and another organiser's flash
sale give the identical `404` "Flash sale not found." (also for product creation); product updates/deletes give one
identical `404` "Sale product not found." for a missing/foreign flash sale, a missing product or a product of another
flash sale (`findByIdAndFlashSaleId` after the owned flash sale was found). Existence is checked before the draft rule.

**Draft-only and locking.** Flash-sale PUT/DELETE and every product create/update/delete start with
`FlashSaleRepository.findByIdAndOrganiserIdForUpdate` (owner-scoped `SELECT ... FOR UPDATE`, held until commit), then
check `FlashSale.requireDraft()` → `409 INVALID_STATE_TRANSITION` ("Only draft flash sales can be edited."). So a
publish/cancel (T028, which must take the same lock or change the status with a conditional update) and any draft
mutation of the same flash sale are serialised: the later one sees the earlier one's committed result. A product
mutation waiting behind a deletion finds no flash sale and gets `404`; an edit can never write `DRAFT` back over a
concurrent status change. `FlashSaleConcurrencyIT` proves this deterministically with the same processlist technique
as `TicketCategoryConcurrencyIT` (no fixed sleeps).

```mermaid
sequenceDiagram
    participant O as Organiser
    participant C as OrganiserSaleProductController
    participant S as OrganiserSaleProductService
    participant D as MySQL
    O->>C: PUT /organiser/flash-sales/{fs}/products/{p} + JWT
    C->>C: validate SaleProductRequest (400 on field errors)
    C->>S: update(CurrentUser.id(), fs, p, draft)
    S->>D: SELECT ... FROM flash_sales WHERE id = fs AND organiser_id = me FOR UPDATE
    D-->>S: row (or none → 404)
    S->>D: SELECT ... FROM sale_products WHERE id = p AND flash_sale_id = fs
    D-->>S: row (or none → 404)
    S->>S: FlashSale.requireDraft() (409) + SaleProduct.update rules
    S->>D: UPDATE sale_products ...; COMMIT (lock released)
    S-->>C: SaleProductDetails
    C-->>O: 200 SaleProductResponse
```

Tests: `OrganiserFlashSaleControllerTest`, `OrganiserSaleProductControllerTest` (MVC slices behind the real security
chain), `OrganiserFlashSaleServiceTest`, `OrganiserSaleProductServiceTest` (lock-first ordering, scoping),
`FlashSaleTest`/`SaleProductTest` (update rules), and against MySQL `OrganiserFlashSaleApiIT`,
`OrganiserSaleProductApiIT`, `FlashSaleConcurrencyIT` and `SaleProductRepositoryIT` (bulk delete).

### 8.5 Event publish and cancel (T027)

`catalog.api.OrganiserEventLifecycleController` → `catalog.application.EventLifecycleService` → `Event.publish` /
`Event.cancel` and the inventory module's `InventoryService`. Organisers only (the `/api/v1/organiser/**` rule), no
request body, the organiser from `CurrentUser`.

| Endpoint | Result |
|---|---|
| `POST /api/v1/organiser/events/{id}/publish` | `200` event with `status: PUBLISHED`; one ACTIVE pool per ticket category. `404` missing/foreign (identical); `409 INVALID_STATE_TRANSITION` not a draft; `400 INVALID_SALE_CONFIGURATION` no category, or the sale end is not after now (a running sale may be published) |
| `POST /api/v1/organiser/events/{id}/cancel` | `200` event with `status: CANCELLED`; a published event's pools CLOSED. `404` as above; `409 INVALID_STATE_TRANSITION` already cancelled |

**Lifecycle (plan §4.4).** DRAFT → PUBLISHED → CANCELLED, plus DRAFT → CANCELLED; CANCELLED is final and only drafts
are editable, so a published event and its categories are frozen. **Q-07:** a published event can be cancelled even
after tickets were sold; its pools are closed (no new holds), while reservations, orders and money are left as they are
(refunds are out of scope; later customer views can show "event cancelled").

**One transaction, catalog → inventory.** Each operation is one `@Transactional` method of `EventLifecycleService`:

1. `EventRepository.findByIdAndOrganiserIdForUpdate` locks the owned event row until commit — the same lock T022's
   edit and every T023 category mutation take first, so all changes to one event are serialised.
2. Categories are read under the lock, so the pools are provisioned from exactly the committed categories.
3. `Event.publish(categoryCount, now)` / `Event.cancel(now)` apply the rules; the change is flushed.
4. Inventory through its public application service only (D-03): `createPool(TICKET_CATEGORY, categoryId,
   sellableQuantity)` per category, or `closePools(TICKET_CATEGORY, categoryIds)` when a PUBLISHED event is cancelled
   (a draft has no pools). Both use `Propagation.REQUIRED`, so they join this transaction, and catalog never catches
   their exceptions: a duplicate pool (`InventoryPoolAlreadyExistsException`, 409) or an inconsistent pool
   (`IllegalStateException`, 500) rolls back the status change and every pool written in the attempt.

```mermaid
sequenceDiagram
    participant O as Organiser
    participant S as EventLifecycleService
    participant I as InventoryService
    participant D as MySQL
    O->>S: POST /organiser/events/{id}/publish + JWT
    S->>D: BEGIN; SELECT ... FROM events WHERE id = ? AND organiser_id = me FOR UPDATE
    D-->>S: event (or none → 404)
    S->>D: SELECT ... FROM ticket_categories WHERE event_id = ? ORDER BY id
    S->>S: Event.publish(count, now) (409 / 400)
    S->>D: UPDATE events SET status = 'PUBLISHED', updated_at = ?
    loop each category
        S->>I: createPool(TICKET_CATEGORY, categoryId, sellableQuantity)
        I->>D: INSERT inventory_pools (... ACTIVE)
    end
    S->>D: COMMIT (event lock released)
    S-->>O: 200 {status: PUBLISHED}
```

**Concurrency outcomes** (all proven deterministically in `EventLifecycleConcurrencyIT`): two publishes — the second
waits for the lock, then sees PUBLISHED → 409, pools exist once; cancel behind publish — the new pools are closed;
publish behind cancel → 409, no pools; a category create/update behind publish → 409; publish behind category changes →
pools from the committed values. Never CANCELLED with ACTIVE pools, never PUBLISHED with missing pools.

Tests: `EventLifecycleTest`, `EventLifecycleServiceTest`, `OrganiserEventLifecycleControllerTest`, and against MySQL
`EventLifecycleApiIT` (incl. the publish and cancel rollback cases) and `EventLifecycleConcurrencyIT`.

### 8.6 Flash-sale publish and cancel (T028)

The flash-sale mirror of §8.5, with the same structure and guarantees:
`catalog.api.OrganiserFlashSaleLifecycleController` → `catalog.application.FlashSaleLifecycleService` →
`FlashSale.publish` / `FlashSale.cancel` and `InventoryService` with `InventorySourceType.SALE_PRODUCT`.

| Endpoint | Result |
|---|---|
| `POST /api/v1/organiser/flash-sales/{id}/publish` | `200` flash sale with `status: PUBLISHED`; one ACTIVE `SALE_PRODUCT` pool per product (total = available = sellable quantity). `404` missing/foreign (identical, "Flash sale not found."); `409 INVALID_STATE_TRANSITION` not a draft; `400 INVALID_SALE_CONFIGURATION` no product, or the sale end is not after now |
| `POST /api/v1/organiser/flash-sales/{id}/cancel` | `200` with `status: CANCELLED`; a published flash sale's product pools CLOSED (counters unchanged). `404` as above; `409` already cancelled |

- **Rules.** Identical to events (plan §4.4, Q-07): DRAFT → PUBLISHED → CANCELLED and DRAFT → CANCELLED; CANCELLED is
  final; published flash sales and their products are frozen. The publish-time schedule check is one shared rule,
  `CatalogRules.requirePublishableSaleWindow` (consistent window, end strictly after now; a running sale may be
  published), used by both `Event.publish` and `FlashSale.publish`.
- **One transaction.** `FlashSaleRepository.findByIdAndOrganiserIdForUpdate` (the lock T025's flash-sale edits/deletion
  and every product create/update/delete take first) → products read under the lock → transition → flush →
  `createPool(SALE_PRODUCT, productId, sellableQuantity)` per product, or `closePools(SALE_PRODUCT, productIds)` when
  a PUBLISHED flash sale is cancelled (a draft has no pools). Inventory joins the transaction (`REQUIRED`) and its
  exceptions are never caught, so a duplicate or inconsistent pool rolls back the status change and every pool change.
- **Type scoping.** `closePools` filters on `source_type = 'SALE_PRODUCT'`, so a ticket category that happens to have
  the same numeric id as a product keeps its ACTIVE pool (tested).
- **Concurrency** (`FlashSaleLifecycleConcurrencyIT`, deterministic): double publish → one 409, pools once; cancel
  behind publish → all pools CLOSED; publish behind cancel → 409, no pools; product create/update/delete behind
  publish → 409, nothing changed; publish behind product changes → pools from the committed products.

Tests: `FlashSaleLifecycleTest`, `FlashSaleLifecycleServiceTest`, `OrganiserFlashSaleLifecycleControllerTest`, and
against MySQL `FlashSaleLifecycleApiIT` (incl. the publish and cancel rollback cases) and
`FlashSaleLifecycleConcurrencyIT`.

### 8.7 Public event catalogue (T029)

`catalog.api.PublicEventController` → `catalog.application.PublicEventCatalogueService`. `GET` on `/api/v1/events` and
`/api/v1/events/{id}` is public (`SecurityConfiguration.PUBLIC_CATALOGUE_GET_PATHS`, since T014): no token is needed,
an invalid token is still `401`, and other methods are not public. Read-only.

| Endpoint | Result |
|---|---|
| `GET /api/v1/events?page&size&status` | `{content, page, size, totalElements, totalPages, serverTime}`: PUBLISHED events, ascending id, optionally filtered by derived `saleStatus` (`UPCOMING`/`ON_SALE`/`SOLD_OUT`/`ENDED`; anything else `400 VALIDATION_FAILED`) |
| `GET /api/v1/events/{id}` | the event plus `serverTime`; PUBLISHED or CANCELLED; DRAFT or missing → identical `404` |

Each event: `id, title, description, venue, eventStartsAt, saleStartsAt, saleEndsAt`, the persisted lifecycle `status`
(PUBLISHED/CANCELLED) and the derived `saleStatus`, and `ticketCategories[{id, name, price, perUserLimit,
availableQuantity}]`. No organiser or record-keeping fields. `serverTime` is the injected `Clock`'s UTC time at which
every `saleStatus` in the response was derived, so a client can compute countdown offsets without trusting its own
clock.

**Derived sale status** (`catalog.domain.SaleStatus.derive`, never stored): CANCELLED if the event is cancelled;
`now < saleStartsAt` → UPCOMING; `now >= saleEndsAt` → ENDED (even if sold out); otherwise SOLD_OUT if no category
has stock, else ON_SALE. The window is half-open `[saleStartsAt, saleEndsAt)` at microsecond precision.

**Availability** comes only from inventory: `availableQuantity` is the `available_quantity` of the category's ACTIVE
`TICKET_CATEGORY` pool, read through `InventoryService.findPools` (one query, restricted to the source type). A
CLOSED pool (cancelled event) shows 0, so a cancelled event never looks purchasable. A missing pool for a published
category is an inconsistency: it shows 0 (fail closed; the configured sellable quantity is never used instead) and is
logged as a warning. The list filter uses the same rule.

**Queries — a fixed number, no N+1:**

1. `EventRepository.findPublicPage(saleStatus, now, page)`: one native query that filters (status PUBLISHED and the
   derived-status rule in SQL), orders by id and pages in MySQL, plus its count query. The stock part is an `EXISTS`
   over `ticket_categories` ⋈ `inventory_pools` (`source_type = 'TICKET_CATEGORY'`, `status = 'ACTIVE'`,
   `available_quantity > 0`). This is the one place catalog reads an inventory table directly, read-only, under
   decision D-26; `PublicEventCatalogueIT` checks that the SQL and Java rules agree for every status.
2. `TicketCategoryRepository.findByEventIdInOrderByEventIdAscIdAsc(pageEventIds)`: all categories of the page.
3. `InventoryService.findPools(TICKET_CATEGORY, categoryIds)`: all their pools.

The response is assembled in memory from that bounded data; no lazy association is touched. Measured with Hibernate
statistics: 4 statements for a page of 10 events with 30 categories (3 when Spring Data skips the count for a short
first page), 3 for a detail.

Tests: `SaleStatusTest`, `PublicEventCatalogueServiceTest`, `PublicEventControllerTest`, and against MySQL
`PublicEventCatalogueIT` (movable test `Clock`, statement counts).

### 8.8 Public flash-sale catalogue (T030)

`catalog.api.PublicFlashSaleController` → `catalog.application.PublicFlashSaleCatalogueService`: §8.7 applied to flash
sales and their products, with the same public-GET security, visibility, filter values, validation, envelope and
`serverTime`.

| Endpoint | Result |
|---|---|
| `GET /api/v1/flash-sales?page&size&status` | `{content, page, size, totalElements, totalPages, serverTime}`: PUBLISHED flash sales, ascending id, optionally filtered by derived `saleStatus` |
| `GET /api/v1/flash-sales/{id}` | the flash sale plus `serverTime`; PUBLISHED or CANCELLED; DRAFT or missing → identical `404` "Flash sale not found." |

Each flash sale: `id, title, description, saleStartsAt, saleEndsAt, status, saleStatus` and `products[{id, name,
description, price, perUserLimit, availableQuantity}]`. No organiser, sellable-quantity or record-keeping fields.

**One set of rules.** The derived status is the shared `SaleStatus.derive` (no flash-sale copy); availability is the
product's ACTIVE `SALE_PRODUCT` pool via `InventoryService.findPools(SALE_PRODUCT, ...)` (CLOSED → 0, missing → 0 plus
a warning). Because the lookup is scoped by source type, a `TICKET_CATEGORY` pool with the same numeric id is never
used (tested in `PublicFlashSaleCatalogueIT` and verified over HTTP).

**Queries** mirror §8.7: `FlashSaleRepository.findPublicPage` (one native query + count; the stock `EXISTS` joins
`sale_products` to `inventory_pools` with `source_type = 'SALE_PRODUCT'`, under D-26), then
`SaleProductRepository.findByFlashSaleIdInOrderByFlashSaleIdAscIdAsc` and one `findPools` call. Measured: 4 statements
for a page of 10 flash sales with 30 products (3 for a short first page), 3 for a detail.

Tests: `PublicFlashSaleCatalogueServiceTest`, `PublicFlashSaleControllerTest`, and against MySQL
`PublicFlashSaleCatalogueIT` (movable test `Clock`, SQL = Java status for every flash sale, statement counts).

## 9. HTTP request flow

How a request will travel through the system once the planned tasks exist. Steps marked *(T0xx)* are not implemented
yet: today the backend's REST endpoints (authentication, `/users/me`, admin user management, and the organiser event,
ticket-category and flash-sale APIs — see README "Implemented endpoints") are called directly, not through the Next.js
BFF, and the Actuator `health` (public) and `info` (authentication required) endpoints exist alongside them.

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
    F->>F: correlation ID + MDC, JWT authentication + role check (T014–T017)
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
2. **Servlet filters** run first: the correlation-ID filter (assigns the ID, response header, MDC), then the Spring
   Security chain (T014: CORS, stateless secure-by-default rules, 401/403 ProblemDetails; T016: JWT bearer authentication; T017:
   role authorities and URL role rules, D-06). See §6.
3. The owning module's **controller** binds the JSON body to a DTO and validates it (Bean Validation).
4. The **application service** applies business rules and object-ownership checks, and runs a **short transaction**.
   Stock and state changes are conditional updates whose affected-row count is checked (D-13). Slow external calls,
   such as the payment provider, happen outside transactions (D-16).
5. The response is a DTO as JSON. Any error becomes an RFC 9457 `ProblemDetail` with a machine-readable `code`; no
   stack traces or SQL are returned (D-05).

Background jobs (hold expiry, payment timeout, outbox publisher, admission batches) follow the same
`application → infrastructure → MySQL` path without the HTTP layers, claim work with conditional updates or
`SELECT … FOR UPDATE SKIP LOCKED`, and are idempotent (D-18).


## 10. Inventory: pools and the stock invariant (T026)

The `inventory` module owns the authoritative stock counters (D-12). Migration `V5__create_inventory_pools.sql` creates
only the `inventory_pools` table; `InventoryPool` (`inventory.domain`) maps it, `InventoryPoolRepository`
(`inventory.infrastructure`) persists it, and `InventoryService` (`inventory.application`) is the module's public
contract. No endpoint: pools are internal and become visible through the public catalogue (T029/T030).

| Column | Type | Meaning |
|---|---|---|
| `source_type` | `VARCHAR(20)` `ascii_bin` | `TICKET_CATEGORY` or `SALE_PRODUCT` |
| `source_id` | `BIGINT` | `ticket_categories.id` or `sale_products.id`, depending on `source_type` |
| `total_quantity` | `INT` | units the pool will ever sell (the item's `sellable_quantity` at publish time) |
| `available_quantity` | `INT` | units that can still be held |
| `held_quantity` | `INT` | units held by active reservations |
| `sold_quantity` | `INT` | units of confirmed orders |
| `status` | `VARCHAR(20)` `ascii_bin` | `ACTIVE` (holds allowed) or `CLOSED` (sale cancelled) |
| `created_at`, `updated_at` | `DATETIME(6)` UTC | as every other table |

**Polymorphic source.** `(source_type, source_id)` identifies the catalogue item; `uk_inventory_pools_source` makes it
unique, so a ticket category and a sale product each have at most one pool, while ticket category 7 and sale product 7
each get their own. `source_id` alone is not unique. There is **no foreign key** from `source_id`: an ordinary foreign
key references exactly one table, and this column points into one of two tables. Consistency comes from the flow
instead: the catalog module creates the pool for an item it has just locked, in its publish transaction (T027/T028),
and catalogue items of a published sale are never deleted (deletion is draft-only, T023/T025). Two nullable FK
columns or one pool table per source were not chosen: every later table (reservations, tickets, customer usage)
references a single pool id, whatever the item is. Apart from the primary key and the unique key, which also serves the
lookup by source (`findBySourceTypeAndSourceId`, for the public availability of T029/T030), there are no indexes: pools
are read and changed by primary key.

**The invariant, enforced by MySQL.** CHECK constraints keep every pool consistent whatever code writes to it:

| Constraint | Rule |
|---|---|
| `ck_inventory_pools_total_non_negative`, `..._available_non_negative`, `..._held_non_negative`, `..._sold_non_negative` | each counter `>= 0` |
| `ck_inventory_pools_quantities_balance` | `available_quantity + held_quantity + sold_quantity = total_quantity` (SRS §4.1) |
| `ck_inventory_pools_status`, `ck_inventory_pools_source_type` | exact enum names, compared as `BINARY` (no `'ACTIVE '`, no `'active'`) |
| `ck_inventory_pools_source_id_positive` | `source_id > 0` |
| `ck_inventory_pools_updated_not_before_created` | `updated_at >= created_at` |

So no unit can be created or lost, and none can be held or sold twice: an oversell (holding more than is available) is
a negative `available_quantity`, which MySQL rejects with error 3819. These CHECKs are the last line of defence, not
the allocation mechanism: T031's hold/release/confirm are single conditional `UPDATE`s (`... WHERE available_quantity
>= :qty`, D-13) with affected-row checks, which never violate them (and a CHECK violation would surface as an
`UncategorizedSQLException`, §3). The counters are mapped `updatable = false` and the entity has no mutators, so JPA can
never write them back over a concurrent conditional update.

**Pool creation.** `InventoryService.createPool(NewInventoryPool(sourceType, sourceId, sellableQuantity))` provisions an
`ACTIVE` pool with `total = available = sellableQuantity` and nothing held or sold, and returns `InventoryPoolDetails`.
The command carries plain values, so catalog needs no inventory internals and inventory none of catalog's entities
(D-03); `inventory` stays a leaf that depends only on `shared`. Source id and quantity must be positive
(`IllegalArgumentException` otherwise: programming errors, as the catalogue item was validated already).
Pools are provisioned **when an event or flash sale is published** (T027/T028), never for drafts: while a draft is
edited, its `sellable_quantity` is configuration, not stock.

- **Transactions.** `@Transactional` (`REQUIRED`): it joins the publish transaction, so all pools of a sale are created
  atomically with its status change and a failure leaves no partial pools; alone it runs in its own transaction.
- **Closing (T027).** `InventoryService.closePools(sourceType, sourceIds)` is the cancellation counterpart: one
  conditional `UPDATE ... SET status = 'CLOSED', updated_at = ? WHERE source_type = ? AND source_id IN (...) AND status
  = 'ACTIVE'` (`InventoryPoolRepository.closeActivePools`), restricted to one source type, never touching the counters
  and deleting nothing. Every listed item must have had an ACTIVE pool; if fewer rows changed, an
  `IllegalStateException` reports the inconsistency and rolls back the caller's transaction. Also `REQUIRED`. Used by
  event cancellation (§8.5) and, with `SALE_PRODUCT`, by flash-sale cancellation (§8.6).
- **Duplicates.** The unique key is the authority; there is no read-before-insert check (it could not stop a race).
  A second insert for the same source waits for the first transaction's uncommitted row and fails with MySQL 1062 once
  it commits (or succeeds if it rolls back). Exactly a violation of `uk_inventory_pools_source` becomes
  `InventoryPoolAlreadyExistsException` (a `ConflictException`, existing code `409 INVALID_STATE_TRANSITION`: a pool
  exists only for a published item); other integrity failures are rethrown unchanged. Either way the caller's
  transaction is rolled back. T027/T028 check and change the sale's status under its row lock first, so this is a backstop.

```mermaid
sequenceDiagram
    participant P as Catalog publish (T027/T028)
    participant I as InventoryService
    participant D as MySQL
    P->>D: BEGIN; UPDATE events/flash_sales SET status = 'PUBLISHED' WHERE id = ? AND status = 'DRAFT'
    loop each ticket category / sale product
        P->>I: createPool(NewInventoryPool(type, itemId, sellableQuantity))
        I->>D: INSERT inventory_pools (total = available = qty, held = sold = 0, ACTIVE)
        D-->>I: id (or 1062 on uk_inventory_pools_source → InventoryPoolAlreadyExistsException, rollback)
        I-->>P: InventoryPoolDetails
    end
    P->>D: COMMIT (status change and all pools together, or nothing)
```

Tests: `InventoryPoolTest` (initial state, invariant, argument rules, no public mutators, enum names),
`InventoryServiceTest` (mocked repository: creation, duplicate mapping, other failures rethrown, invalid commands),
`InventoryMigrationScriptTest` (V5 only creates its table, no FK, CHECK values equal the enum names), and against
MySQL `InventorySchemaIT` (Flyway V1–V5, Hibernate validation, column types, exactly two indexes, no FK, all CHECKs
enforced), `InventoryPoolRepositoryIT` (save/find, the same id for both source types, duplicates, and **direct
`UPDATE`s via `JdbcTemplate` that try to break each CHECK**: each rejected with error 3819 naming the constraint and
the row unchanged; a multi-row update rejected as a whole; legitimate counter moves accepted) and `InventoryServiceIT`
(stored values, duplicates, a deterministic race between two creations, rollback with the caller's transaction).
