# TixRush — Requirements Summary

> **What this is:** a condensed working reference of
> [`TixRush_Software_Requirements_Specification.pdf`](TixRush_Software_Requirements_Specification.pdf)
> (SRS **v1.0**, 17 December 2026, status "Baseline proposal"), so that individual tasks do not need to re-read the whole PDF.
>
> **What this is not:** a replacement for the SRS. The PDF remains the authoritative source for the **original**
> requirements. If wording here seems ambiguous or incomplete, check the cited SRS section.
>
> **Labels used below:**
> - **[SRS]** — original requirement, paraphrased closely; identifiers (FR-xx, NFR-xx) are unchanged.
> - **[PLAN]** — a newer decision recorded in `IMPLEMENTATION_PLAN.md` (decision IDs D-xx). The plan wins where it is newer.
> - **[CHANGED]** — an SRS item that has been refined or superseded; see §14.
>
> Summary created 2026-12-19. Update it only when the SRS or a plan decision changes, and record the change in §15.

---

## 1. Purpose and scope (SRS §1)

- **[SRS]** TixRush is a web platform for scheduled high-demand ticket sales and limited-quantity flash sales. Its
  central objective is to **allocate scarce inventory correctly while many users compete for it**, with no
  overselling, no duplicate orders, and no inconsistent reservation/payment states.
- **[SRS]** Event ticket categories and flash-sale products share **one inventory and reservation workflow**:
  discover sale → (optional) waiting room → controlled access → temporary hold → simulated checkout → confirmed
  order + digital tickets.
- **[SRS] Goals (§1.3):** never exceed sellable inventory with confirmed + active held quantities; stay correct under
  concurrent requests and client retries; fair, controlled admission; safe recovery from expired holds, failed
  payments, timeouts and duplicate callbacks; measurable performance/reliability via tests and observability; a
  complete, demonstrable portfolio project with a credible path to deployment.

### Out of scope for the first release (SRS §1.4)
- Real payment processing or storing card data (use a simulated provider).
- Native mobile apps (responsive web only).
- Assigned-seat maps, seat adjacency rules, resale marketplaces, refunds, chargebacks.
- Multi-region active-active deployment and enterprise-scale infrastructure.
- Machine-learning bot detection or sophisticated fraud scoring.

### Definitions (SRS §1.5)

| Term | Meaning |
|---|---|
| Inventory | Sellable quantity for a ticket category or flash-sale product |
| Hold | Temporary allocation reducing available quantity while checkout is pending |
| Reservation | A customer request and its lifecycle (hold, expiry, confirmation, cancellation) |
| Idempotency key | Client-supplied unique key making retries safe from duplicate effects |
| Waiting room | Controlled admission limiting how many users enter a sale workflow |
| Overselling | Allocating or confirming more units than the configured sellable quantity |
| Outbox | DB-backed record of events published reliably after a transaction commits |

## 2. User roles (SRS §2.2)

| Role | Capabilities |
|---|---|
| Customer | Register/login, browse sales, join queue, reserve, checkout, view orders and tickets |
| Organiser | Create/manage events and products, sale windows, ticket categories, pricing, inventory |
| Administrator | Manage accounts and content, inspect sales/reservations, suspend abusive activity, view audit records |

## 3. Assumptions and environment (SRS §2.1, §2.3, §2.4)

- **[SRS]** Browser client ↔ Spring Boot REST API; **MySQL is authoritative** for users, sale configuration,
  inventory, reservations, orders and payment records. Redis may hold ephemeral queue state, rate limits and
  short-lived tokens but must **never be the sole authority for inventory correctness**.
- **[SRS]** Sale times stored in **UTC**, rendered in the user's local timezone.
- **[SRS]** First release uses a simulated payment gateway with controllable success, failure and timeout outcomes.
- **[SRS]** Email may be stubbed/logged; in-app status is authoritative for the demo.
- **[SRS]** One application deployment and one primary MySQL database are sufficient.
- **[SRS]** Development may run directly on the host OS; containers not required initially.
- **[CHANGED]** SRS §2.3 names React + TypeScript with Vite — superseded by Next.js (see §14).

## 4. Functional requirements (SRS §3)

Priority: **Must** = first complete release · **Should** = valuable follow-up · **Could** = optional.

### 4.1 Authentication and access control
| ID | Pri | Requirement |
|---|---|---|
| FR-01 | Must | Customers can register and authenticate. |
| FR-02 | Must | Issue and validate secure authentication tokens; enforce role-based access. |
| FR-03 | Must | Organiser and administrator endpoints reject unauthorised roles. |
| FR-04 | Should | Users can view and update basic profile information. |

### 4.2 Sale and catalogue management
| ID | Pri | Requirement |
|---|---|---|
| FR-05 | Must | Organisers create, edit, publish and cancel events and flash-sale products. |
| FR-06 | Must | Organisers configure sale start/end times, price, total sellable quantity and per-customer purchase limits. |
| FR-07 | Must | Events support multiple ticket categories, each with its own price and inventory. |
| FR-08 | Must | Customers browse published and currently eligible sales. |
| FR-09 | Must | Prevent invalid sale configurations (e.g. negative quantities, end time before start time). |

### 4.3 Waiting room and admission
| ID | Pri | Requirement |
|---|---|---|
| FR-10 | Should | When enabled, customers can join the waiting room before or during the configured admission window. |
| FR-11 | Should | Issue a unique, expiring queue token and maintain a queue position or equivalent admission order. |
| FR-12 | Should | Admit users in controlled batches according to configured capacity. |
| FR-13 | Should | Reservation API validates admission tokens; rejects expired, invalid or already-consumed tokens. |
| FR-14 | Should | Queue state is recoverable or safely re-established after an application restart. |

### 4.4 Reservation and inventory
| ID | Pri | Requirement |
|---|---|---|
| FR-15 | Must | Customers request a quantity of a ticket category or sale product. |
| FR-16 | Must | Atomically allocate inventory only when sufficient sellable quantity remains. |
| FR-17 | Must | Create a temporary hold with a configurable expiry time. |
| FR-18 | Must | Enforce per-customer and per-reservation quantity limits. |
| FR-19 | Must | Reject requests for inactive, not-yet-open, ended or sold-out sales. |
| FR-20 | Must | Expired or cancelled holds release their inventory **exactly once**. |
| FR-21 | Must | A hold cannot be confirmed after it has expired or been released. |
| FR-22 | Must | Reservation creation supports idempotency keys; retrying the same logical request does not create multiple holds. |

### 4.5 Checkout, payment and orders
| ID | Pri | Requirement |
|---|---|---|
| FR-23 | Must | Customers initiate checkout for a valid active hold. |
| FR-24 | Must | Simulated payment provider supports success, failure and timeout outcomes. |
| FR-25 | Must | Payment requests and callbacks are processed idempotently. |
| FR-26 | Must | A successful payment confirms the reservation and creates **one** order. |
| FR-27 | Must | Failed or timed-out payment creates no confirmed order; apply a **documented** retry or release policy. |
| FR-28 | Must | Customers view order status and purchase history. |
| FR-29 | Must | Generate a unique digital ticket reference for each confirmed ticket unit or order allocation. |

### 4.6 Notifications and administration
| ID | Pri | Requirement |
|---|---|---|
| FR-30 | Should | In-app updates for hold creation, expiry, payment outcome and purchase confirmation. |
| FR-31 | Must | Administrators view sale, inventory, reservation, order and payment summaries. |
| FR-32 | Should | Administrative actions affecting sale state or inventory are audit logged. |
| FR-33 | Could | Email notifications for confirmed orders and expiring holds. |

## 5. Business rules: inventory and concurrency (SRS §4.1, §4.3, §6.6)

- **[SRS] Inventory invariant (§4.1):** for each inventory pool, at every committed state:
  `available + active held + confirmed = configured sellable quantity` (subject to explicitly recorded adjustments).
  No transaction may make any component negative or allocate beyond the configured total.
- **[SRS] Core reservation flow (§4.3):**
  1. Validate sale status, customer limits, requested quantity, and any waiting-room admission token.
  2. Start a **short** DB transaction; atomically decrement available inventory only if enough remains.
  3. Create a reservation row with unique id, expiry timestamp, state and idempotency key.
  4. Commit; return hold details and expiry time.
  5. Process payment **outside** the inventory transaction; never hold DB locks while calling a payment system.
  6. On successful, valid payment, transition the reservation and create the order **exactly once**.
  7. On expiry or permitted failure, use a conditional state transition and restore inventory **in the same transaction**.
- **[SRS] Implementation note:** a conditional update such as
  `UPDATE inventory SET available = available - :qty WHERE id = :id AND available >= :qty` is a strong starting point;
  check the affected-row count; add DB constraints, unique keys and transactions. **Do not** rely on a frontend
  availability check or a Redis lock as the final overselling safeguard.
- **[SRS] (§6.6)** If Redis is unavailable, fail safely or degrade admission — never bypass inventory safeguards.
- **[PLAN]** Realised as inventory pools with `available/held/sold/total` columns and DB CHECK constraints (D-12, D-13),
  and an atomic per-customer usage counter for FR-18 (D-14).

## 6. Reservation and payment lifecycle (SRS §4.2, §4.4, §4.5)

### 6.1 Original SRS reservation states (§4.2)

| State | Meaning | Allowed next states |
|---|---|---|
| PENDING_PAYMENT | Inventory held, checkout in progress | CONFIRMED, EXPIRED, CANCELLED, PAYMENT_FAILED |
| CONFIRMED | Payment succeeded; allocation final | REFUNDED only in a future scope |
| EXPIRED | Hold deadline passed before confirmation | Terminal |
| CANCELLED | Hold cancelled and inventory released | Terminal |
| PAYMENT_FAILED | Payment failed; release or retry policy applied | Terminal, or PENDING_PAYMENT if retry is explicitly allowed |

**[CHANGED]** The plan adds a `PAYMENT_PROCESSING` state and defines the retry/timeout policy — see
`IMPLEMENTATION_PLAN.md` §4.2 and decisions D-16/D-17. Summary: checkout moves PENDING_PAYMENT → PAYMENT_PROCESSING
(protected from normal expiry until a payment deadline); a failed attempt returns to PENDING_PAYMENT while the hold is
valid and attempts remain, otherwise PAYMENT_FAILED; no callback by the deadline → EXPIRED; a success arriving after
release creates no order and is flagged (refunds out of scope).

### 6.2 Expiry and race handling (§4.4)
- **[SRS]** A scheduled worker finds due holds **in batches**, and must claim or conditionally transition each one so
  that **payment confirmation and expiry cannot both win**.
- **[SRS]** The winning transition and the inventory adjustment commit **atomically**.
- **[SRS]** The worker must be safe to run more than once and after restarts.

### 6.3 Payment consistency (§4.5)
- **[SRS]** Payment is an external side effect; never inside a long-running DB transaction.
- **[SRS]** Use explicit payment and reservation states, idempotency keys, **unique provider transaction references**,
  and a reconciliation path for ambiguous timeouts.
- **[SRS]** The simulated provider must emulate **delayed callbacks** and **duplicate callbacks** so these can be tested.

### 6.4 Reliable event publication (§6.7)
- **[SRS]** When a committed reservation/order transition must trigger other work, write an **outbox event in the
  same MySQL transaction**; a publisher delivers it asynchronously and marks it processed; consumers must be
  idempotent (delivery may repeat).

## 7. Non-functional requirements (SRS §5)

| ID | Requirement |
|---|---|
| NFR-01 Performance | Under the documented test environment/workload: catalogue reads target **p95 ≤ 500 ms**; reservation API target **p95 ≤ 1,000 ms** at the agreed load. These are engineering goals, **not guarantees before measurement**. |
| NFR-02 Correctness | Concurrent load tests demonstrate **zero overselling** and no duplicate confirmed orders for the same idempotent purchase. |
| NFR-03 Availability | A recoverable restart does not lose committed reservations, orders or payment records. |
| NFR-04 Security | Passwords securely hashed; no committed secrets; APIs validate input and enforce object-level and role-level permissions. |
| NFR-05 Reliability | Expiry jobs and asynchronous event publication tolerate retries and duplicate execution. |
| NFR-06 Maintainability | Clear domain boundaries, DTO validation, centralised error handling, migrations, automated tests. |
| NFR-07 Observability | Health information and structured logs; important reservation/payment transitions traceable by **correlation ID**. |
| NFR-08 Usability | Responsive UI clearly shows sale state, queue state, hold expiry, payment outcome and remaining time **without relying on colour alone**. |
| NFR-09 Privacy | Minimise personal data; never store payment-card details. |
| NFR-10 Portability | Configurable for local and hosted environments via environment-specific configuration, without hard-coded secrets or hostnames. |

## 8. Architecture guidance (SRS §6)

- **[SRS]** Modular monolith first (one Spring Boot deployable with separated modules), not microservices. Suggested
  modules: Identity, Catalog, Sale, Queue, Inventory, Reservation, Payment, Order, Notification, Administration, plus
  shared configuration/observability; feature-oriented packages rather than one global controller/service/repository split.
- **[SRS]** Background workers: hold expiry, reconciliation, outbox publishing, notification processing.
- **[SRS] (§6.4–6.5)** Future extraction candidates: Notification, Queue/Admission, Payment integration — only with a
  clear reason; extracted services own their data. A future distributed design would need a gateway, service auth,
  broker, outbox/inbox, tracing and explicit data ownership; reservation/inventory stays the allocation authority.
- **[SRS] Suggested technologies (§6.3):** Spring Web, Security, Data JPA, Bean Validation; MySQL 8.x/InnoDB with
  Flyway; Redis for queue/rate limiting; OpenAPI/Swagger UI; JUnit 5, Mockito, Spring Boot Test, MySQL integration
  tests, k6 or Gatling; Actuator, Micrometer, structured logs, later OpenTelemetry; Maven or Gradle; GitHub Actions CI.
- **[PLAN]** Module set refined to `shared, identity, catalog, inventory, reservation, payment, order, admission,
  notification, audit, admin` (D-01). Events and flash sales share `catalog`.

## 9. Data requirements (SRS §7)

**[SRS]** Conceptual starting model (final names/normalisation/indexes confirmed during implementation):
User, Event, TicketCategory, FlashSale, SaleProduct, Inventory (pool type/id, total, available, version), QueueEntry
(token hash, position, status, expiry), Reservation (user, pool, quantity, status, expires_at, idempotency_key),
Payment (reservation, provider_reference, amount, status, idempotency_key), Order (reservation_id **unique**),
Ticket (ticket_reference **unique**), OutboxEvent, AuditLog.

**[SRS] Data integrity (§7.1):** foreign keys and unique constraints; **DECIMAL** for money (never floating point);
UTC timestamps; unique constraints for idempotency keys within their scope and for provider references; indexes on
sale status/time, inventory pool ids, reservation status/expiry, user order history, queue lookups; Flyway migrations.

**[PLAN]** Concrete table plan: `IMPLEMENTATION_PLAN.md` §4.1.

## 10. API and errors (SRS §8)

- **[SRS]** Versioned REST under `/api/v1`; JSON; standard HTTP status codes; DTOs (not entities); consistent error
  responses; pagination for lists; correlation IDs.
- **[SRS] Example endpoints:** `POST /auth/register`, `POST /auth/login`, `GET /users/me`; `GET /events`,
  `GET /events/{id}`, `POST /organiser/events`; `GET /flash-sales`, `GET /flash-sales/{id}`,
  `POST /organiser/flash-sales`; `POST /sales/{saleId}/queue`, `GET /queue/{token}/status`; `POST /reservations`,
  `GET /reservations/{id}`, `POST /reservations/{id}/cancel`; `POST /reservations/{id}/checkout`,
  `POST /payments/simulated/callback`; `GET /orders`, `GET /orders/{id}`, `GET /tickets/{ticketId}`;
  `GET /admin/metrics`, `GET /admin/reservations`, `GET /admin/audit-logs`.
- **[SRS] Error codes:** `SOLD_OUT`, `SALE_NOT_OPEN`, `SALE_ENDED`, `QUEUE_TOKEN_INVALID`, `HOLD_EXPIRED`,
  `QUANTITY_LIMIT_EXCEEDED`, `IDEMPOTENCY_CONFLICT`, `PAYMENT_FAILED`. Frontend shows helpful messages without stack
  traces or DB details.
- **[CHANGED]** Error format fixed as RFC 9457 ProblemDetail with a `code` field (D-05); queue endpoints adjusted to
  `/sales/{saleType}/{saleId}/queue` and token sent in a header rather than the URL path (T056) to keep tokens out of
  logs. Full planned code list: `IMPLEMENTATION_PLAN.md` §5.1.

## 11. Security requirements (SRS §9)

- **[SRS]** Modern password hashing supported by Spring Security (e.g. BCrypt or Argon2).
- **[SRS]** Signing keys, DB credentials and provider secrets kept outside source control.
- **[SRS]** Validate and authorise every sensitive operation server-side; never trust role or price values from the browser.
- **[SRS]** Rate limits on authentication, queue joining, reservation creation and payment endpoints.
- **[SRS]** HTTPS in hosted environments; secure cookie/token handling for the chosen auth design.
- **[SRS]** Protect against SQL injection (parameterised persistence), XSS (safe rendering), CSRF where cookie auth is
  used, and insecure direct object references.
- **[SRS]** Audit organiser/admin changes; never log passwords, tokens or sensitive payment data.
- **[SRS]** Simulated payment provider never requests or stores real card details.
- **[SRS] Risks (§13):** queue manipulation/bots → opaque signed/unguessable tokens, rate limiting, server-side
  validation, audit logs; payment after hold expiry → explicit state machine, conditional transitions, provider
  idempotency, reconciliation policy.

## 12. Testing and acceptance (SRS §10)

**[SRS] Required test levels (§10.1):** unit tests (allocation rules, state transitions, limits, expiry decisions);
repository/integration tests against **MySQL**; API integration tests (permissions, idempotency, checkout, error
responses); concurrency tests on a deliberately small pool; failure tests (duplicate requests, delayed/duplicate
callbacks, worker restarts, expiry/payment races); frontend tests (queue states, countdowns, reservation outcomes,
checkout feedback); load tests with documented hardware, data set, concurrency and metrics.

**[SRS] Critical acceptance scenarios (§10.2):**

| Scenario | Acceptance condition |
|---|---|
| Oversell prevention | Inventory 100, concurrent demand > 100 → no more than 100 units actively held or confirmed. |
| Idempotent reservation | Same request + same idempotency key → original logical result, no second allocation. |
| Expiry | An expired hold releases its quantity exactly once, including when the worker retries. |
| Payment/expiry race | Only one valid terminal transition wins; inventory and order state remain consistent. |
| Duplicate callback | Repeated success callbacks create no duplicate orders or tickets. |
| Queue admission | Invalid or expired queue tokens cannot reserve inventory. |
| Restart recovery | Committed reservations and orders remain correct after restarting the app and background worker. |

**[SRS] Performance evidence (§10.3):** record throughput, p50/p95/p99 latency, error rate, DB connection usage and
inventory correctness under load; a known-inventory test with many more simultaneous attempts, followed by a DB query
proving the invariant; report the real environment; **no production-scale claims from a laptop benchmark**.

**[SRS] Portfolio evidence (§14):** architecture diagram; sequence diagram for reservation, payment and expiry;
concurrency test report; failure demonstration (duplicate requests and callbacks); API docs and concise README;
explanation of why a modular monolith and what would justify extraction.

## 13. Deployment, delivery and constraints (SRS §11, §12, §15)

- **[SRS] §11.1** Local development without Docker/hosting is acceptable; keep configuration externalised and setup documented.
- **[SRS] §11.2** Introduce Docker Compose once core modules and local integration are stable (backend, frontend,
  MySQL, Redis as appropriate; health checks, volumes, env vars).
- **[SRS] §11.3** Deploy only after functional and concurrency tests pass; managed MySQL where practical, secrets,
  HTTPS, backups, migrations, health checks, logs; single-region demo, clearly labelled as such.
- **[SRS] §11.4** Add GitHub Actions CI **early** (compile, lint, unit and integration tests where feasible).
- **[SRS] §12 roadmap** (P0 Foundation → P1 Core catalogue → P2 Correct reservation core → P3 Checkout → P4
  High-demand controls → P5 Quality and evidence → P6 Containerise and deploy) and the rule: **prove the inventory and
  reservation invariant before investing in queue UI, analytics or visual polish.**
- **[CHANGED]** The plan uses a finer phase breakdown P0–P12 with the same ordering principle (see plan §8). Phase
  numbers in the SRS and the plan do **not** correspond.
- **[SRS] §15 initial decisions:** name TixRush; React + TypeScript **[CHANGED → Next.js]**; Spring Boot/Java; MySQL
  8.x; modular monolith; Redis recommended but not authoritative **[CHANGED → deferred]**; simulated payments;
  containers and hosting deferred; general-admission quantities first (assigned seating later).

## 14. Superseded or refined SRS items

| SRS item | Current position | Where recorded |
|---|---|---|
| §2.3/§6.3/§15 Frontend: React + TypeScript with Vite, React Router, TanStack Query | **Next.js 16 App Router** + React + TypeScript, file-based routing, no React Router; TanStack Query only if a task justifies it | Plan §1 "Differences", CLAUDE.md |
| §6.3 Redis recommended for queue/rate limiting | **Deferred**: MySQL-backed waiting room and in-memory rate limiting first; Redis only after checkpoint T060 | D-20, T059–T061 |
| §6.3 Maven or Gradle | **Maven** (generated project) | Plan §1 |
| Spring Boot version unspecified | **Spring Boot 4.2.1**, Java 21 | Plan §1 |
| §10.1 MySQL integration tests (Testcontainers implied by typical practice) | Local `tixrush_test_db`; GitHub Actions MySQL service in CI; no local Docker | D-21, D-24 |
| §4.2 reservation states | Adds **PAYMENT_PROCESSING**; documented failure/timeout/late-success policy | Plan §4.2, D-16, D-17 |
| §8.1 queue endpoint shapes | `/sales/{saleType}/{saleId}/queue`; token in header, not URL | T056 |
| §8.2 error response format unspecified | RFC 9457 ProblemDetail with `code`, `correlationId` | D-05 |
| §12 roadmap P0–P6 | Plan phases P0–P12 (finer-grained, same priority order) | Plan §8 |
| §7 single `Inventory` entity with `version` | Inventory pool with available/held/sold/total + CHECK constraints; conditional updates instead of optimistic-version locking for allocation | D-12, D-13 |

## 15. Change log

| Date | Change |
|---|---|
| 2026-12-19 | Created from SRS v1.0 (all 12 pages) and plan v1.0 decisions. |
