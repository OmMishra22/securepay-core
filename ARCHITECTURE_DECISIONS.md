# ARCHITECTURE_DECISIONS

## ADR-001: Preserve baseline, evolve incrementally
Baseline tagged `baseline-pre-transformation`. Existing four services are kept; the ledger and payment internals are redesigned in place, legacy endpoints kept deprecated until callers migrate.

## ADR-002: Ledger is the single source of financial truth
Balances live only in ledger-service (projection updated in the same DB transaction as the journal posting). `users.balance` is to be removed. Rationale: removes dual source of truth found in audit.

## ADR-003: One atomic balanced posting per transfer
Replace separate debit/credit calls with a single journal posting (header + N lines, sum(debit)=sum(credit), same currency) executed in one local DB transaction. Rationale: a cross-service two-call debit/credit can never be atomic; the saga's money-moving step becomes one ledger call. Accounts locked in ascending id order (pessimistic) to avoid deadlocks; debit authorization checked under lock.

## ADR-004: Money = BigDecimal, DECIMAL(19,4), currency-aware scale
Never Double/Float. Compare with compareTo. Amounts serialized as strings/BigDecimal in JSON.

## ADR-005: Idempotency keyed by client Idempotency-Key + payload fingerprint
Unique (client_id, idempotency_key); stored SHA-256 request fingerprint; same key + different payload = 422; concurrent duplicate returns the existing transaction. Replaces auto-generated timestamp correlation ids.

## ADR-006: Timeouts are unknown outcomes, not failures
Saga must query/retry idempotent ledger operations before compensating; compensation only after confirmed non-posting or confirmed posting that needs reversal. No remote calls inside long DB transactions.

## ADR-007: Secrets from environment only
No default credentials in code or compose; `.env.example` with placeholders. DB users per service with least privilege (replace root).

## ADR-008: Legacy single-sided API becomes an adapter over journals
Each legacy debit/credit/reverse posts a balanced journal against SYSTEM:CLEARING, keeping existing callers working while the ledger stays balanced. Removed after Phase 1.2 migrates callers.

## ADR-009: Lock first, read second for idempotent posting
Accounts are locked (id order) before the reference lookup so a concurrent duplicate, under MySQL REPEATABLE READ, observes the winner's committed journal and replays it rather than failing a funds check. Unique constraints on `reference` and `reverses_journal_id` are the final guard.

## ADR-010: Flyway owns the schema
`ddl-auto: none`; immutability enforced by DB triggers plus Hibernate @Immutable. Spring Boot stays on 3.1.6 for now (upgrade deferred until builds can be verified).

## Open decision
Spring Boot upgrade target (3.3.x/3.4.x on Java 17) to be fixed at the start of Phase 1.1, once Maven resolution is available to verify it.

## ADR-011: Saga state mapping, leases and compensation policy
Generic saga steps DEBIT_PENDING/DEBITED/CREDIT_PENDING collapse into POSTING because the ledger posts debit and credit in one atomic journal; CREDITED is renamed COMPLETED. State is persisted (with an append-only `saga_events` row, one local transaction) before every remote call. A DB lease (`lease_until`, atomic conditional UPDATE) guarantees one executor per payment across threads and instances; expired leases make crashed executors recoverable. Unknown outcomes back off exponentially (bounded) and end in MANUAL_REVIEW, never FAILED. Compensation = the ledger's idempotent reversal journal (original journal untouched). A confirmed ledger refusal of a reversal (e.g. recipient already spent the funds) goes to MANUAL_REVIEW for an operator, never silently dropped or forced. Operator retry resumes the stuck step from saga history.

## ADR-012: Dedicated auth-service, RS256 JWT, opaque rotating refresh tokens
Identity is a separate service owning its own database (justified: credentials and audit must not share a DB with business data). Access tokens are RS256 JWTs verified by other services through the public JWKS; only auth-service holds the private key (no shared symmetric secret). Authorization is permission-based (`hasAuthority('PAYMENT_REVERSE')`); roles are bundles of permissions stored in the DB. Refresh tokens are opaque, hashed at rest, single-use with family revocation on reuse. No default credentials: the first ADMIN comes only from environment and must change its password; until then its token carries no authorities. Trade-off: stateless access tokens cannot be revoked before expiry (10 min TTL, refresh revoked immediately on deactivation or role change).

## ADR-013: Maker-checker enforced in the database update, owned by the service that owns the operation
Approval state lives next to the thing it guards (payment-service for reversals) instead of a generic approval service: the execution path is an in-process call to the idempotent saga compensation, avoiding a distributed callback with its own retry problem. The decision is ONE conditional UPDATE (`status = PENDING AND maker <> checker AND not expired`), so concurrent approvers cannot both win and self-approval is impossible even if upstream checks are bypassed. At most one PENDING request per payment via a unique key over a generated column. The direct reversal permission was removed (OPERATOR requests, FINANCE_APPROVER approves). The same pattern (table + conditional update + permission pair) is reused for other sensitive operations; a generic engine is deferred until a third use case justifies it.

## ADR-014: config-service as a parameter catalogue with maker-checker; fail closed, last-known-good
Business parameters (payment limits, kill switch) live in a dedicated config-service (own DB), modelled on Oracle-style SYS_PROPERTIES: a fixed catalogue of typed, range-checked keys seeded by migration (arbitrary keys cannot be invented through the API), changed only by an approved change request. Approval applies the value, writes the append-only history row and records the decision in ONE local transaction, with optimistic base-version check (stale requests roll back and stay pending). Consumers (payment-service) cache for 30 s, keep using the last known good value if config-service is down, and REFUSE new payments if no policy was ever loaded: limits are never invented. Policy is checked before a transaction row exists and never blocks replays or recovery of in-flight payments, so toggling the kill switch cannot strand money. Not made dynamic yet: auth lockout, saga retry (read at startup); candidates for a later unit. Service discovery: Docker/Compose DNS suffices at this scale; a registry is deferred (Phase 4.3 decision).

## ADR-015: No separate service registry (Phase 4.3 decision)
Services are addressed by Docker Compose DNS names and URLs come from environment/config; there is one instance per service, so Eureka/Consul would add a component, a failure mode and startup ordering without removing any real problem. Health is exposed per service (`/actuator/health`) and aggregated by the one-click scripts and later the operations UI. Revisit if horizontal scaling or non-Compose deployment (Kubernetes DNS/Services would again make a registry unnecessary) requires it.

## ADR-016: Transactional outbox + Kafka, at-least-once with consumer idempotency
payment-service writes an `outbox_events` row in the SAME local transaction as the saga transition that caused it (COMPLETED, FAILED, REVERSED, MANUAL_REVIEW), so an event exists if and only if the transition committed; there is no dual write to Kafka. `OutboxPublisher` relays rows in id order to topic `payments.events` (key = transaction id, so one payment's events stay ordered per partition) with acks=all and an idempotent producer; a row is marked published only after the broker ack and the batch stops at the first failure to preserve order. A crash between ack and mark yields a duplicate, never a loss, so every event carries `eventId` and consumers must deduplicate. Single-node KRaft broker on the internal network (dev scale); PLAINTEXT within the private network is a documented dev choice, not a production posture.

## ADR-017: Idempotent event consumer with dead-letter topic
Kafka is at-least-once, so notification-service makes handling idempotent in the database: `processed_events.event_id` (primary key) is inserted in the same transaction as the notifications, so "handled" and "effects exist" cannot diverge; offsets are committed only after that transaction (container ack mode, no auto-commit). Failures are classified: malformed messages are non-retryable and parked immediately on `payments.events.DLT`; transient errors retry with a fixed back-off, then are parked too, so a poison message cannot stall a partition and is never silently lost. The synchronous HTTP notification call and its shared secret were removed from the payment saga: a notification outage can no longer slow or fail a payment, and the event is the single integration path. Notifications are a read-only API protected by JWT permission and ownership.

## ADR-018: Reconciliation is a read-only audit with immutable evidence
Ledger integrity checks live in ledger-service (it owns the data) and run in a single read-only snapshot so concurrent postings cannot cause false alarms. The job only reports: it never edits balances or journals, because repairing history by mutation would defeat the ledger; corrections are new compensating journals approved through maker-checker. Each run and its findings are stored append-only (DB triggers) so an auditor can trust the record. Humans reach it through JWT permissions; the service-to-service ledger API keeps its separate credentials. Cross-service reconciliation (payments vs ledger) belongs to payment-service, which already knows both sides' references (Phase 6.2).

## ADR-019: Payment-to-ledger reconciliation owned by payment-service; unknown is not missing
payment-service holds the intent (state, amount) and already knows the ledger reference scheme (`PAYMENT:{id}`, `REV:PAYMENT:{id}`), so it performs the cross-service audit through the ledger's existing read API; no shared database and no new service. Rules are a pure, unit-tested class separate from I/O. Only payments past a short settle delay are audited so in-flight saga steps do not raise false alarms. A ledger lookup that fails is UNVERIFIED (run status INCOMPLETE), distinct from a 404, which is real evidence of absence; this is the same rule as the saga's "a timeout is not a failure". FAILED_BUT_POSTED is deliberately the loudest finding: it means the saga believes no money moved while the ledger disagrees. Like ledger reconciliation, the job reports and stores evidence only.

## ADR-020: Audit evidence stays with the owning service
Every sensitive operation must be attributable, but evidence is stored where the operation happens: identity and user administration in auth `audit_log` (append-only by trigger), maker-checker decisions in the approval tables with maker, checker and outcome, parameter changes in config history, saga steps in `saga_events` (now with `actor` for human-initiated steps), reconciliation in run tables (`triggered_by`). A central audit service or copy was rejected: it would add a dual-write problem and a second source of truth for no benefit at this scale. The operations UI queries the owners and presents one timeline; if cross-service search is ever needed, it can be built from the existing Kafka events.

## ADR-021: nginx gateway and same-origin SPA; tokens in memory
The UI is a static SPA served by nginx, which also reverse-proxies `/api/*` to the services. This gives one public entry point, no CORS configuration (and no wildcard-origin mistakes), an explicit allow-list of routable endpoints (internal and service-to-service APIs are unreachable from outside), per-IP rate limiting on sign-in, and CSP/security headers in one place. Spring Cloud Gateway was rejected: it adds a JVM service and framework coupling without features we need. Upstreams are resolved per request through Docker DNS so start order cannot break the gateway. Token handling: the short-lived access token lives only in JS memory; the opaque single-use refresh token is kept in sessionStorage so a reload does not sign the user out. This is XSS-sensitive, so the CSP forbids inline and third-party scripts; an httpOnly-cookie BFF would be stronger and is the documented upgrade path. Client-side permission checks only hide navigation: every endpoint enforces its permission on the server.


## ADR-022: Customers cannot fund themselves; funding is a reviewed staff operation
Self-service "add funds" lets any customer mint money, which is unacceptable for a ledger-backed bank even in a demo. `DEPOSIT_OWN` is removed from the CUSTOMER role (auth migration V6) and `POST /users/{id}/deposit` now requires `FUNDING_POST`, which no role holds (stale tokens carrying `DEPOSIT_OWN` are refused too). Funding will return as a maker-checker flow (a staff maker proposes a credit, a different approver confirms, posting uses a deterministic idempotency key). Until then there is deliberately no way to credit an account.

## ADR-023: UI design language
"Banknote security print": cool paper, cheque-ink indigo, a single saffron foil thread, generative guilloche rosettes (drawn once on arrival, static under reduced motion), one self-hosted variable typeface (Bricolage Grotesque, same-origin so the CSP stays strict). Heavy styling is reserved for the balance note; the review step mimics a cheque with the amount in Indian-system words so the figure is cross-checked.

## ADR-024: Funding by approval lives in user-service
Customer credits are proposed by a maker (`FUNDING_REQUEST`, operators and finance approvers) and decided by a different person (`FUNDING_APPROVE`, finance approvers). The decision is one conditional UPDATE (pending, unexpired, checker different from maker), so concurrent or repeated decisions cannot both win. Approval and the ledger credit are separate steps: the credit uses the ledger reference `DEPOSIT:FUNDING-{id}`, so retrying "Confirm credit" can never credit twice, and a timeout leaves the request APPROVED (never POSTED or failed by assumption). The request row is the durable audit trail (maker, checker, note, times). Placed in user-service because it already owns customer accounts and the deposit path; reusing payment-service's approval table was rejected because it is keyed to payment transactions. Limit and expiry come from `securepay.funding.*` properties. Known limit: user-service builds its schema with Hibernate `ddl-auto: update` (pre-existing); moving it to Flyway is pending.

## ADR-025: Least-privilege database users and generated secrets
- Services no longer connect as MySQL root. A one-shot `db-init` container (`mysql/bootstrap.sh`, idempotent) creates one schema and one user per service (`sp_user`, `sp_auth`, `sp_config`, `sp_payment`, `sp_ledger`, `sp_notification`), each with privileges on its own database only. This enforces database ownership per service at the database level.
- No secret is stored in `docker-compose.yml`. Compose reads them from `.env` and fails fast (`${VAR:?}`) when one is missing.
- `scripts/securepay.(ps1|sh)` generate every missing secret with a cryptographic RNG (alphanumeric only, so values are safe in SQL and URLs) on first run, never overwrite existing values, and never print them. `.env` is git-ignored (chmod 600 on Linux/macOS).
- Compatibility: if a `mysql-data` volume already exists and `MYSQL_ROOT_PASSWORD` is absent, the launcher keeps the legacy root password so the existing database stays reachable; `reset-environment` replaces it.
- Compose `--wait` plus per-service healthchecks make the launcher return only when the stack is up. Current healthchecks are "server answers" probes; real readiness comes with actuator in the monitoring unit.
- Trade-off: the bootstrap script runs with root credentials and so is a trusted operation; per-service users cannot create other databases.

## ADR-026: Observability on a private management port
- Every service runs actuator on port 8081 (`management.server.port`), separate from the API port. The gateway routes only `/api/...` to 8080, and 8081 is not published, so health and metrics are reachable only on the internal Docker network. A dedicated highest-precedence security chain (`ManagementSecurityConfig`, matched by local port) lets Docker and Prometheus probe without a token; API-port security is unchanged.
- Container healthchecks now call `/actuator/health` (includes the database), so "healthy" means ready, not merely "process answers".
- Metrics: Micrometer Prometheus registry; JVM, HTTP (rate, errors, latency percentiles), Hikari pool. Prometheus (7-day retention) is internal-only; Grafana is published on `127.0.0.1:3001` only, with a generated admin password and a provisioned "SecurePay overview" dashboard. No custom business counters yet.
- Audit IPs: auth-service trusts `X-Forwarded-For` (`forward-headers-strategy: native`). Safe because the gateway overwrites the header with the connection address and services are not reachable from outside. On Docker Desktop (Windows/macOS) the gateway still sees Docker's NAT address, so local audit IPs may still show a Docker address; on a Linux host they are the real client addresses.

## ADR-027: Refresh token in an HttpOnly cookie
- Problem: a refresh token in `sessionStorage` can be stolen by any injected script (XSS). The access token already lives only in memory and expires in 10 minutes.
- Decision: login and refresh set `sp_refresh` as `HttpOnly; SameSite=Strict; Path=/api/auth` (session cookie, `Secure` when `AUTH_COOKIE_SECURE=true`). The JSON body no longer carries the refresh token. Refresh and logout read the cookie and additionally require the custom header `X-Requested-With: securepay-web` (defence in depth against cross-site requests). A rejected refresh clears the cookie. Single-use rotation and theft detection are unchanged.
- The browser keeps only a non-secret "signed in" hint in `sessionStorage` to decide whether to ask the server for a new access token after a reload.
- Not addressed: a script that can run in the page can still call the API while the page is open; the strict Content-Security-Policy at the gateway is the control for that. Non-browser API clients must now keep the cookie themselves.

## ADR-028: Container and dependency hardening
- Java service images run as a non-root user; compose adds `no-new-privileges` and `cap_drop: ALL` (the JVM needs no capabilities and listens on unprivileged ports).
- The web app moves to react-router 7 because every 6.x release carries unfixed advisories; only declarative routing is used, so the change is a version bump. CI audits production npm dependencies and fails on high severity.
- nginx stays as the root-master image to keep port 80 and the existing healthchecks; the trade-off is recorded in SECURITY_REVIEW.md.

## ADR-029: Spring Boot 3.5 and explicit 4xx for framework client errors
- Spring Boot 3.1 no longer receives fixes; all services moved to 3.5.16 (same major line, so no Jakarta or API migration). Boot 4 stays a separate, planned migration.
- Spring 6.1+ raises `NoResourceFoundException` for unknown paths instead of answering 404 itself. Each service's catch-all handler would have turned that, and wrong-method or malformed-body requests, into HTTP 500. Every service now maps these client mistakes to 404/405/415/400 explicitly. Found because Dependabot's upgrade PR failed `NotificationSecurityTest`.

## ADR-030: Optional HTTPS mode through a compose override
- `docker-compose.https.yml` (selected by `-Https` / `--https`, remembered in a git-ignored `.https` marker) adds a one-shot `tls-init` that creates a self-signed certificate in a volume, publishes 3443, makes port 80 redirect (health stays plain for Docker), turns on HSTS and sets `AUTH_COOKIE_SECURE=true`. The launchers select it through `COMPOSE_FILE`, so every `docker compose` call, including stop and reset, sees the same services.
- The gateway image is mode-agnostic: `nginx.conf` includes `listen.conf` and `hsts.conf`, which default to plain HTTP and no HSTS; the override mounts the HTTPS variants. One nginx config, no duplicated routes.
- HSTS lifetime is 60 seconds locally on purpose: browsers apply it to the host name `localhost`, which would otherwise affect other local projects for a year. Raise it for a real domain.
- Self-signed certificates are for local demonstration only; a deployment mounts a real certificate and key at `/etc/nginx/tls`.
