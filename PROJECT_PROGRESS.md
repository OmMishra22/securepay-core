# PROJECT_PROGRESS

**Current phase:** Phase 1. Units 1.1 and 1.2 VERIFIED by owner (`mvn clean test` green in ledger, payment, user: 0 failures). Unit 1.3 (payment idempotency) WRITTEN, awaiting owner run.
**Baseline:** git tag `baseline-pre-transformation` (commit 8fe3922).
**Last updated:** 2026-12-03
**Branches:** `transformation/phase-0-audit` (pushed), `transformation/phase-1-ledger` (unit 1.1)

## Completed
- Phase 0 static audit of all 4 services (no frontend, no tests, no embedded ZIPs exist in this repo; this repo is the canonical source).

## Verification status (honest)
- VERIFIED here (javac + harness, 5,022 checks, 0 failures): `posting/` package (PostingRules: balance rule, currency precision, positive amounts, net effects, mirror/reversal nets to zero, fingerprint stability, 5,000 randomized balanced postings).
- VERIFIED by owner locally (2026-12-02, `mvn -B test`): whole ledger-service compiles; `PostingRulesTest` 8/8 pass.
- NOT YET RUN: Flyway migration on real MySQL, JPA mappings, controllers, and `PostingServiceIntegrationTest` (Testcontainers MySQL: concurrent overspend, concurrent duplicate reference, mismatch conflict, reversal idempotency, DB-level immutability, whole-ledger-sums-to-zero). javac syntax pass found no syntax errors (only missing-dependency errors).
- FIRST ACTION ON A WORKING MACHINE: `cd ledger-service && mvn test` (needs Docker for the IT). Fix whatever fails before building on it.
- Push works since the GitHub App was installed. Tag `baseline-pre-transformation` failed to push twice (remote hung up); exists locally only.

## Current architecture (as found)
Spring Boot 3.1.6 / Java 17 / MySQL 8, one MySQL container with 4 schemas, all as `root`.
- user-service (public :8080): users CRUD, deposit, balance, payment initiation, history. Calls ledger/payment over HTTP Basic + `X-Internal-Secret`.
- payment-service (internal): `POST /payments`, `GET /payments/history/{userId}`. Saga INITIATED->DEBITED->CREDITED, FAILED, REVERSED.
- ledger-service (internal): `POST /ledger/{debit|credit|reverse}`, `GET /ledger/history/{userId}`. Signed single-sided entries; balance = sum of history. SYSTEM account userId=0.
- notification-service: `GET /notifications/{userId}` (JWT, NOTIFICATION_READ_OWN + ownership). Notifications are created only by the Kafka consumer (Phase 5.2); the old POST endpoint was removed.

## Critical findings (priority order)
**P0 financial**
1. `Double` used for all money (User, Transaction, LedgerEntry, DTOs, balance sums).
2. Ledger is not double-entry: debit and credit are separate non-atomic calls, no journal header, no balance projection, entries are mutable (setters), no balance check on debit (overdraft possible).
3. Double spend: balance check in user-service (`calculateBalance`) and debit in ledger are separate; no locking (TOCTOU).
4. Idempotency is fake: `correlationId` is auto-generated from `currentTimeMillis` when absent; no Idempotency-Key, no payload fingerprint/mismatch detection; find-then-insert race (unique index exception unhandled).
5. Saga bugs: whole `processPayment` is one `@Transactional` around remote HTTP calls; any exception in credit (incl. timeout) is treated as failure and triggers reversal (unknown outcome mishandled); after a successful reversal the code throws, and the outer catch overwrites REVERSED with FAILED; if reversal itself fails, txn is marked FAILED with the debit still posted (money lost, no recovery); no step history, retries, backoff or recovery worker; notification sent twice on that path.
6. Failures silently become 0.0 balance (`getBalance`, `getSystemAccountBalance`).
7. Deposit ids = `-System.nanoTime()` (non-deterministic, not idempotent); partial failure leaves SYSTEM debit without user credit. `POST /users/{id}/deposit` has no authorization (anyone can mint money).
8. `User.balance` column duplicates ledger truth; `saveUser` not transactional (user persisted even if deposit fails); `User` entity is the request body (mass assignment of id/balance).

**P0 security**
9. No end-user authentication/RBAC. Hardcoded in-memory credentials in code (`gateway-password`, `payment-password`, `ledger-password`, `notification-password`), hardcoded `INTERNAL_SECRET=secret-key` defaults, MySQL root password in compose, services connect as root. user-service hardcodes payment-service URL and credentials in the controller.
10. IDOR: any caller can read any user's balance/history/notifications and initiate payments from any `fromUserId`; `GET /users` exposes all PII. payment-service trusts `fromUserId` from body; no `@Valid` on PaymentRequest (null/negative amount, self-transfer).

**P1**
11. `ddl-auto: update` + `show-sql: true`, no Flyway. Spring Boot 3.1.6 is out of support (upgrade). Dockerfiles run as root, no healthchecks. MySQL port 3307 published. No actuator/metrics/tracing.
12. Docs mismatch code: README says Java 11+ (pom needs 17); IMPLEMENTATION_SUMMARY/API_REFERENCE describe bank-account linking endpoints that do not exist. Docs must be rewritten from verified behavior only.
13. Zero automated tests.

## Unit 1.1 delivered (ledger-service)
- Flyway `V1__double_entry_ledger.sql`: `ledger_accounts` (DECIMAL(19,4), balance projection, @Version, allow_negative + CHECK), `journals` (UNIQUE reference, UNIQUE reverses_journal_id, request fingerprint), `journal_entries` (CHECK amount>0), DB triggers blocking UPDATE/DELETE on journals/entries, seeded SYSTEM:EXTERNAL and SYSTEM:CLEARING (INR).
- `PostingService`: validate -> lock accounts in id order (PESSIMISTIC_WRITE) -> idempotency check -> currency/active/funds check under lock -> append entries -> update projections, one local tx. Concurrent duplicate reference handled via unique-constraint catch + replay; same reference with different payload = 409; reversal = mirror journal, once only, idempotent.
- New API: `POST /ledger/accounts`, `GET /ledger/accounts/{id}`, `GET /ledger/accounts/{id}/entries`, `POST /ledger/journals`, `GET /ledger/journals/{id}`, `GET /ledger/journals/by-reference/{ref}`, `POST /ledger/journals/{id}/reverse`.
- Legacy `/ledger/debit|credit|reverse|history` kept as deprecated adapter: each call = balanced journal vs SYSTEM:CLEARING; debits now enforce funds; amounts BigDecimal. History JSON now has `journalId`/`reference` instead of `transactionId`; `amount` still signed.
- Removed mutable `LedgerEntry`/`LedgerRepository`. Old `ledger_entries` data is NOT migrated (pre-production; add a V2 migration if real data matters).
- Known gaps in 1.1: internal auth still the old shared-secret/Basic mechanism with defaults (Phase 3/ADR-007); no list endpoint for journals; reversal fails with INSUFFICIENT_FUNDS if the recipient already spent the money (policy for that goes to the saga/ops queue in Phase 2); DB user needs TRIGGER privilege (root today).

## Unit 1.2 delivered (branch `transformation/phase-1-2-money-and-ledger-api`, UNVERIFIED beyond a javac syntax pass)
- payment-service: `BigDecimal` request/entity/response; `@Valid` + Bean Validation (positive ids, amount > 0, <= 4 dp), self-transfer rejected. The saga now does ONE atomic ledger journal (`POST /ledger/journals`, reference `PAYMENT:{txnId}`) instead of debit then credit. No DB transaction around remote calls. Outcomes: ledger 2xx -> CREDITED; ledger 4xx -> FAILED (nothing posted, atomic); timeout/5xx/IO -> stays INITIATED ("outcome unknown", retry with same correlationId is safe). Balances in the response are `null` if unreadable, never 0. Reversal-after-credit-failure code removed (no longer applicable). Concurrent same-correlationId insert handled.
- user-service: `users.balance` removed from the entity (ledger is the only balance source); `CreateUserRequest`/`UserResponse` DTOs (no mass assignment of id); `LedgerClient` + `PaymentClient` (URLs/credentials from env: `LEDGER_*`, `PAYMENT_URL/USER/PASSWORD`, `PAYMENT_CURRENCY`); deposit = one journal DEBIT SYSTEM:EXTERNAL / CREDIT user with optional `Idempotency-Key` header (reference `DEPOSIT:{key}`, generated UUID if absent); ledger failures are 503/400/409, not 0.0; advisory balance pre-check removed (ledger enforces funds under lock). Initial deposit failure -> 503 telling the caller user N exists and to retry deposit with key `INITIAL-N`.
- API behaviour changes: insufficient funds now returns 200 with status FAILED from the payment (was 400 from the pre-check); amounts are exact decimals; `GET /users/{id}` no longer returns `balance`; `POST /users` body keeps `balance` as the optional initial deposit.
- Tests written (not yet run): `TransactionSagaServiceTest` (7), `BalanceServiceTest` (8) using Mockito.
- Known gaps: NO authentication yet (anyone can still call deposit; any user id is readable) = Phase 3. Idempotency-Key + payload fingerprint for payments = unit 1.3 (correlationId replay of a final transaction still ignores payload differences). Existing dev databases must be recreated (`docker compose down -v`): `transactions.amount` is a `double` column and `ddl-auto: update` will not change it; old ledger data is not migrated. States are still INITIATED/CREDITED/FAILED/REVERSED (full saga state set = Phase 2).

## 2026-12-04 test-run findings (ledger-service)
- Run 1: Docker env OK after `docker-java.properties`. Migration V1 failed: my sed corrupted `CURRENT_TIMESTAMP(6)` (fixed, 3767ab8).
- Run 2: MySQL error 1419 creating triggers: binary logging is on by default in MySQL 8 and the Testcontainers `test` user lacks SUPER. Fix: start the test container with `--log-bin-trust-function-creators=1` (triggers are deterministic SIGNAL-only, so safe) and set the same flag in docker-compose so future least-privilege DB users work. Triggers kept; immutability test unchanged. No Flyway repair needed: the DB is an ephemeral container, and the later "Validate failed" errors were just the half-applied V1 from the same container. For a persistent dev DB that ran the failed V1 (MySQL DDL is not transactional), recreate it: `docker compose down -v`.
- 2026-12-04 owner run: ledger-service BUILD SUCCESS (rule tests + integration tests incl. concurrency, idempotency, reversal, immutability on real MySQL). payment-service: 6/7 pass; the failure was a missing stub in my test plus a non-null-safe `exchange(...).getBody()` (fixed). user-service did not compile: `UserController.createUser` still called removed `saveUser` (fixed). Lesson: my javac syntax check had hidden "cannot find symbol" errors; use a missing-method listing instead.
- 2026-12-04 later: owner re-run, all three modules BUILD SUCCESS, Failures 0, Errors 0, Skipped 0. Units 1.1 and 1.2 verified (unit + real-MySQL integration for ledger; Mockito unit tests for payment/user).

## Unit 1.3 delivered (branch `transformation/phase-1-3-payment-idempotency`, awaiting owner run)
- `POST /payments` takes the `Idempotency-Key` header (falls back to body `correlationId`; neither = 400). Key format `[A-Za-z0-9._:-]{1,100}`. Each transaction stores a SHA-256 fingerprint of (from, to, normalised amount; 10 = 10.00). Same key + different payload = 422 `IDEMPOTENCY_KEY_REUSED`. Repeat of a final transaction returns it with `replayed: true` and `Idempotent-Replay: true`; retry of an INITIATED one re-posts the same ledger reference (exactly-once at the ledger). Concurrent duplicate insert (duplicate key or deadlock-loser) adopts the winner's row. Response echoes the key in the `Idempotency-Key` header.
- user-service forwards header -> correlationId; generates `pay-<uuid>` only when the client sends no key.
- Pure logic verified here (12 checks). Written, not yet run: updated `TransactionSagaServiceTest`, new `PaymentIdempotencyIntegrationTest` (Testcontainers MySQL, 12 threads same key => 1 transaction row, 1 ledger reference).
- Known gaps: two concurrent in-flight duplicates may both send the success notification (harmless duplicate message); existing rows without a fingerprint skip the payload check (old dev data only); payment-service still uses `ddl-auto: update` (Flyway for saga tables arrives in Phase 2).

## Plan
**Phase 1 remaining**
- 1.2 (DONE, unverified) payment-service + user-service: BigDecimal everywhere, `@Valid` DTOs, call `/ledger/journals` (one atomic transfer instead of debit then credit), remove 0.0 fallbacks, drop `users.balance`, deposits via journal with deterministic reference, fix hardcoded payment URL/creds.
- 1.3 (DONE, awaiting run) Idempotency-Key header + request fingerprint + unique (client, key) in payment-service.
- 1.4 End-to-end invariant tests across services.
**Phase 2** persistent saga (full state set, step history, recovery worker, unknown-outcome handling). Then Phases 3-9 per project instructions.

## Blockers / needs from owner
1. Build/test runs on the OWNER's machine (Windows, Docker + Maven OK); the Claude sandbox cannot reach Maven Central or Docker. Owner runs `mvn -B test` in `ledger-service` and pastes output. Integration test renamed from `*IT` (not picked up by surefire; it was skipped) to `PostingServiceIntegrationTest`. Do not start unit 1.2 until it passes.
- 2026-12-02 run: integration test could not start (Testcontainers 1.18 vs Docker Engine 29 API minimum 1.44, "Status 400" empty body). Fix: `ledger-service/src/test/resources/docker-java.properties` with `api.version=1.44`; proper fix is Testcontainers >= 1.21.4 with the Boot upgrade. Awaiting re-run.

## Next recommended task
Owner: `git fetch`, `git checkout transformation/phase-1-3-payment-idempotency`, `mvn clean test` in payment-service (Docker running) and user-service. Then merge phase-1 branches and start Phase 2 (persistent saga: full state set, step history, recovery worker, Flyway for payment-service).

## Phase 2.1 — Persistent saga (branch `transformation/phase-2-1-persistent-saga`) — VERIFIED (owner: payment-service and user-service `mvn clean test` green, 0 failures/errors)
- payment-service: Flyway V1 (`transactions`, `saga_events`), `TransactionState` machine (INITIATED, POSTING, COMPLETED, FAILED, COMPENSATION_PENDING, COMPENSATING, REVERSED, MANUAL_REVIEW), `RetryPolicy` (bounded exponential backoff), `SagaStore` (transition + history in one local tx), lease claim, `SagaRecoveryWorker` (`saga.recovery.*` props), unknown outcome -> backoff -> MANUAL_REVIEW (never FAILED). CREDITED renamed COMPLETED.
- Verified: javac harness for pure logic; owner ran full `mvn clean test` incl. Testcontainers integration tests, all green.
- Dev DB must be recreated (`docker compose down -v`): schema is now Flyway-managed.
- Next: 2.2 compensation (COMPENSATION_PENDING/COMPENSATING reversal, manual-review endpoints), ADR-011 (state mapping).

## Phase 2.2 — Compensation (PR #5, merged) — VERIFIED (owner: payment-service `mvn clean test` green)
- payment-service: Flyway V2 (`compensation_reason`), `requestReversal` (COMPLETED -> COMPENSATION_PENDING -> COMPENSATING -> REVERSED via ledger by-reference lookup + `/journals/{id}/reverse`), refusal -> MANUAL_REVIEW, unknown -> backoff, worker also resumes compensation states, `retryManualReview`, endpoints `GET /payments/{id}`, `/events`, `POST /reverse`, `/manual-review/retry`, `InvalidStateException` (409). ADR-011 added. 8 new unit tests.
- Pending: owner runs `mvn clean test` in payment-service. Phase 2.1 merged (PR #4, verified).
- Next: Phase 3 (JWT/RBAC, secure admin bootstrap; protect these operator endpoints), then Phase 4 maker-checker for reversals.

## Phase 3.1 — auth-service (PR #6, merged) — VERIFIED (owner: auth-service `mvn clean test` green)
- New module `auth-service` (port 8084, `authdb`): Flyway schema (roles, role_permissions, auth_users, auth_user_roles, refresh_tokens, append-only audit_log with triggers); RS256 JWT (access 10m, claims roles/permissions/cid, JWKS at `/.well-known/jwks.json`); opaque refresh tokens stored as SHA-256, single-use rotation with reuse detection (family revoke); lockout after N failures with generic 401s; password policy; registration (CUSTOMER), change-password, restricted token while a password change is pending; admin APIs (`/admin/users` list/create/deactivate/activate/unlock/reset-password, `PUT /roles`, `/admin/audit`, `/admin/roles`) each guarded by `@PreAuthorize` permissions; guards: no self-deactivation/self-role-change, last-admin protection; secure bootstrap admin only from `AUTH_BOOTSTRAP_ADMIN_*` env (no default credentials).
- Tests written (pending owner run): `PasswordPolicyTest`, `AuthFlowIntegrationTest` (Testcontainers + MockMvc, 11 scenarios).
- Known limits: access tokens stay valid until expiry after deactivation (<=10 min, by design); registration does not yet create/link the user-service profile (`customer_id`), planned in 3.2; other services do not yet validate JWTs (3.2).
- Next: 3.2 JWT resource-server in user/payment/ledger (ownership checks, operator permissions, replace hardcoded service credentials/`secret-key`).

## Phase 3.2a — JWT resource servers (branch `transformation/phase-3-2-resource-servers`) — NOT YET VERIFIED
- user-service and payment-service: stateless JWT resource servers (RS256 via auth-service JWKS, issuer validated), basic-auth in-memory users removed. Every endpoint has `@PreAuthorize`; customer endpoints also require ownership (`@ownership.owns`, token claim `cid` == resource id), checked BEFORE any lookup (no existence leak). Operator endpoints need PAYMENT_REVERSE / SAGA_MANUAL_RETRY / PAYMENT_READ_ANY / LEDGER_READ_ANY; user directory and creation need USER_READ / USER_WRITE.
- user-service forwards the caller's JWT to payment-service (payment-service re-checks permission and ownership); AccessDenied now maps to 403.
- INTERNAL_SECRET, LEDGER_*, NOTIFICATION_* are now REQUIRED environment values in user/payment (no code defaults). Payment-service published on port 8082 for operators.
- Tests added: `PaymentSecurityTest`, `UserSecurityTest` (MockMvc, JWT post-processor). Existing payment tests updated for required properties.

## Phase 3.2b (same branch) — secrets and customer linking — NOT YET VERIFIED
- ledger/notification: no default `secret-key` or built-in service users; `INTERNAL_SECRET`, `LEDGER_USER/PASSWORD`, `NOTIFICATION_USER/PASSWORD` are required environment values. `docker-compose.yml` takes them from `.env` (`${VAR:?}`); `.env.example` added, `.env` git-ignored. Local run now needs: copy `.env.example` to `.env` and edit.
- Registration now creates the banking profile in user-service via `POST /internal/profiles` (X-Internal-Secret, constant-time compare; existing email refused) and stores its id as `customer_id`, which becomes token claim `cid`. Admin-created CUSTOMER users get a profile too (fullName/phone required). Profile outage -> 503, no auth user created.
- Tests: `AuthFlowIntegrationTest` updated (+2 scenarios, profile client mocked); ledger IT given required properties.
- Known issues: services still connect to MySQL as root (least-privilege DB users pending, ADR-007); one orphan profile is possible if a crash hits between profile creation and auth save; no CORS yet (Phase 7).
- Next: owner verifies 3.2a+3.2b together; then Phase 4 (config management, service registry, maker-checker for reversals and admin actions).

- Verification (owner, 2026-12-05): auth-service 16/16 and ledger-service 17/17 green. user-service and payment-service test compilation failed (`JwtRequestPostProcessor.authorities` needs `GrantedAuthority[]`, not `List<SimpleGrantedAuthority>`); fixed in both security tests, re-run pending.

- Phase 3.2 VERIFIED (owner, 2026-12-05): auth 16/16, ledger 17/17, user and payment green after the test-compile fix. Merged to `main` (PR #7).

## Phase 4.1 — Maker-checker for reversals (PR #8, merged) — VERIFIED (owner: payment and auth green)
- payment-service: Flyway V3 `approval_requests`; `ApprovalService` (request/approve/reject/list/expiry), `POST /payments/{id}/reverse` now files a request (202); `/payments/approvals` list, `/approve`, `/reject`; atomic decision in `ApprovalRequestRepository.decide`; 403 `SELF_APPROVAL`. ADR-013.
- auth-service: Flyway V2: `PAYMENT_REVERSE` removed; OPERATOR gets `PAYMENT_REVERSE_REQUEST`; new role FINANCE_APPROVER (`PAYMENT_REVERSE_APPROVE`).
- Tests written (owner to run): `ApprovalServiceTest` (8), `ApprovalIntegrationTest` (4, real MySQL incl. 8-way concurrent approvers), `PaymentSecurityTest` updated; auth `AuthFlowIntegrationTest` assertion updated.
- Next: 4.2 config-service (parameter store with history, payment limits read from it), 4.3 service catalog/health.

## Phase 4.2 — config-service (PR #9, merged) — VERIFIED (owner: config, payment, auth green)
- New module `config-service` (port 8085, `configdb`): Flyway schema (`sys_properties`, append-only `sys_property_history`, `config_change_requests` with one pending change per key); seeded keys `payment.enabled`, `payment.min-amount`, `payment.max-amount`; maker-checker (CONFIG_REQUEST -> CONFIG_APPROVE, approver != maker, enforced in the update); value validation (`PropertyValidator`, harness-verified); `GET /config`, `/config/{module}/{key}/history`, `POST /config/changes`, `/changes/{id}/approve|reject`; service read `GET /internal/config/{module}` with X-Internal-Secret.
- auth-service Flyway V3: CONFIG_READ/CONFIG_REQUEST (ADMIN), CONFIG_APPROVE (FINANCE_APPROVER).
- payment-service: `PolicyProvider` (config-service client, 30 s cache, last-known-good, fail closed), limits/kill switch enforced before a row is created; 400 for amount out of range, 503 when disabled/unavailable; replays and recovery unaffected. Compose entries added. ADR-014.
- Tests written (owner to run): config `PropertyValidatorTest`, `ConfigFlowIntegrationTest` (7, MySQL); payment `TransactionSagaServiceTest` (+3 policy tests); payment integration tests now mock `PolicyProvider`.
- Next: 4.3 service catalog/health decision, then Phase 5 (Kafka + outbox).

## Phase 5.1 — Outbox + Kafka producer (PR #10, merged) — VERIFIED (owner: payment-service 52 tests, 0 failures)
- payment-service: Flyway V4 `outbox_events`; `SagaStore.transition` writes the outbox row in the same transaction (PAYMENT_COMPLETED/FAILED/REVERSED/NEEDS_REVIEW); `OutboxPublisher` (ordered, acks=all, idempotent producer, marks published after ack, stops batch on failure); topic `payments.events` (3 partitions); `outbox.enabled` toggle; compose gets a KRaft Kafka broker (internal network) and `KAFKA_BOOTSTRAP_SERVERS`. ADR-016.
- Tests written (owner to run): `TransactionSagaServiceTest` (+2 outbox tests; SagaStore constructor updated), `OutboxKafkaIntegrationTest` (MySQL + Kafka Testcontainers: published once, keyed by txn id, eventId header), existing integration tests run with `outbox.enabled=false`.
- The direct HTTP notification call from the saga is still in place (removed in 5.2 once the consumer exists).
- Next: 5.2 notification-service Kafka consumer with idempotent processing (processed_events), Flyway for notification schema, remove the HTTP call.

## Phase 5.2 — notification-service Kafka consumer (PR #11, merged) — VERIFIED (owner: notification, payment, auth all green)
- notification-service: consumes `payments.events` (group `notification-service`); `PaymentEventHandler` records `processed_events(event_id)` and the notifications in ONE transaction, so redelivered events are skipped (unique `(event_id,user_id)` as a second guard). Messages per type: COMPLETED (sender+receiver), FAILED (sender), REVERSED (both), NEEDS_REVIEW (sender). Unknown types ignored; malformed JSON is non-retryable; other failures retry (fixed back-off, configurable) then go to `payments.events.DLT`.
- Flyway V1 (adopts legacy Hibernate-created table) and V2 (event columns, AUTO_INCREMENT ids, `processed_events`); `ddl-auto: none`.
- Security: JWT resource server, `GET /notifications/{userId}` needs `NOTIFICATION_READ_OWN` (auth-service Flyway V4, CUSTOMER) and `cid` ownership. Removed: POST /notifications, `INTERNAL_SECRET`/`NOTIFICATION_USER`/`NOTIFICATION_PASSWORD` for this service.
- payment-service: HTTP `sendNotification` and `NOTIFICATION_*` settings removed (events are the only path); compose/.env.example updated; notification-service now published on 8083.
- Tests added: `NotificationSecurityTest` (5), `PaymentEventConsumerIntegrationTest` (3, MySQL+Kafka Testcontainers: exactly-once on duplicate delivery, DLT for poison message without blocking, unknown/malformed handling).
- Owner to run: `mvn clean test` in notification-service, payment-service, auth-service (Docker Desktop running).
- Known: failure reason is intentionally not shown to the receiver; DLT has no replay tooling yet (Phase 6/7 ops UI); Kafka PLAINTEXT dev-only.
- Next: Phase 6.1 reconciliation (ledger vs payment records, invariant checks) and audit.

## Phase 6.1 — Ledger integrity reconciliation (PR #12, merged) — VERIFIED (owner: ledger-service and auth-service green)
- ledger-service: `ReconciliationService` runs read-only checks in ONE snapshot transaction (REPEATABLE READ): global debits = credits, per-journal balance, empty journals, stored balance vs sum of entries (drift), negative balance on non-negative accounts, reversal amount mismatch. Reports only; never repairs.
- Evidence stored append-only (`reconciliation_runs`, `reconciliation_findings`, Flyway V2, update/delete blocked by triggers). Hourly scheduler (`reconciliation.schedule.*`, logs ERROR on discrepancies) plus API: `POST /ledger/reconciliation/runs` (RECONCILIATION_RUN, attributed to caller), `GET /ledger/reconciliation/runs[/{id}]` (RECONCILIATION_READ).
- ledger-service now has a JWT filter chain for `/ledger/reconciliation/**` only; all other endpoints remain service-to-service basic auth + internal secret.
- auth-service Flyway V5: OPERATOR run+read; AUDITOR and FINANCE_APPROVER read.
- Tests: `ReconciliationIntegrationTest` (6: clean, valid reversal, immutability, drift, unbalanced/empty/global, negative + reversal mismatch; MySQL Testcontainers), `ReconciliationSecurityTest` (4).
- Owner to run: `mvn clean test` in ledger-service and auth-service.
- Next: 6.2 payment-service vs ledger reconciliation (COMPLETED/REVERSED/FAILED payments against journals `PAYMENT:{id}`), then audit trail views.

## Phase 6.2 — Payment vs ledger reconciliation (PR #13, merged) — VERIFIED (owner: payment-service green)
- payment-service: `PaymentLedgerChecker` (pure rules) compares each recently changed payment with the ledger via `LedgerReader` (`GET /ledger/journals/by-reference/...`): COMPLETED needs journal `PAYMENT:{id}` with debits=credits=amount and no reversal; REVERSED needs original + `REV:PAYMENT:{id}` of the same amount; FAILED must have NO journal; unresolved in-flight states older than 15 min are reported as STUCK_PAYMENT. Codes: MISSING_JOURNAL, AMOUNT_MISMATCH, MISSING_REVERSAL, REVERSED_IN_LEDGER_ONLY, FAILED_BUT_POSTED, STUCK_PAYMENT.
- A ledger that cannot be asked yields UNVERIFIED payments and run status INCOMPLETE; never a false "missing". 404 = genuinely absent.
- `PaymentReconciliationService`: window (24 h) and settle delay (120 s, excludes in-flight saga steps), max 500 payments per run, one run at a time per instance (409 otherwise), run + findings persisted in ONE transaction (`payment_recon_runs`/`payment_recon_findings`, Flyway V5, append-only by code; no DB triggers here yet). Hourly scheduler logs ERROR on discrepancies.
- API: `POST /payments/reconciliation/runs` (RECONCILIATION_RUN), `GET /payments/reconciliation/runs[/{id}]` (RECONCILIATION_READ). Permissions already exist from auth V5.
- Tests: `PaymentLedgerCheckerTest` (9), `PaymentReconciliationIntegrationTest` (4, MySQL), `PaymentReconciliationSecurityTest` (4). Existing integration tests disable the scheduler.
- Owner to run: `mvn clean test` in payment-service.
- Known: evidence tables not trigger-protected (needs `log-bin-trust-function-creators` in payment test containers); no per-account owner check (amount and state only).
- Next: 6.3 audit trail view (central read of auth audit + approvals + reconciliation for operators), then Phase 7 frontend.

## Phase 6.3 — Operator attribution and audit filters (PR #14, merged) — VERIFIED (owner: payment-service and auth-service green)
- Audit review found one real gap: an operator's manual retry of a MANUAL_REVIEW payment (a financial action) had no actor. payment-service Flyway V6 adds `saga_events.actor`; `SagaStore.transition(..., actor)`; `retryManualReview(id, actor)` records the authenticated user; `GET /payments/{id}/events` now exposes `actor`. Reversals were already attributable: the approval row holds maker and checker, and the saga event detail references the approval id. Reconciliation runs record `triggered_by`. Auth, user and config changes are audited in auth `audit_log` / config history.
- auth-service: `GET /admin/audit` accepts optional `actor`, `action`, `outcome` filters (exact match) besides paging.
- Tests: `TransactionSagaServiceTest` now asserts the actor on OPERATOR_RETRY; `PaymentSecurityTest` adjusted; `AuthFlowIntegrationTest.auditTrail...` covers the filters.
- Decision: no separate audit microservice or central copy. Each service keeps the evidence for what it owns (ADR-020); the operations UI (Phase 7) will present them together.
- Owner to run: `mvn clean test` in payment-service and auth-service.
- Next: Phase 7 frontend (CORS + API gateway decision first).

## Phase 7.1 — Frontend foundation and gateway (branch `transformation/phase-7-1-frontend-foundation`) — VERIFIED (owner ran the full stack in Docker: registered, signed in via http://localhost:3000, overview renders from real APIs)
- `frontend/` (React 18 + TypeScript + Vite, pinned versions, lockfile committed): sign-in, self-registration, forced password change, security page (change password), permission-aware shell/navigation (`nav.ts` lists only existing pages), customer Overview (real balance from `/users/{cid}/balance` and activity from notification-service), design system in `styles.css` (ledger-paper look: sage paper, red margin rule, pen-blue actions, double-underlined totals; light and dark; mobile layout; visible focus; reduced motion respected).
- Auth client: access token in memory only; refresh token in sessionStorage; single-flight refresh on 401 (refresh tokens are single use), retry once; a definite 401/400 on refresh signs out, a network failure does not.
- Gateway: nginx serves the UI and proxies `/api/{auth,admin,users,payments,config,notifications}/` and `/api/ledger/reconciliation/` to the services over the internal network; everything else under `/api/` is 404 (`/internal/*`, ledger posting API, actuator are never routed). Same origin, so no CORS. Per-IP rate limits (login 10/min), security headers (CSP, nosniff, frame deny, referrer, permissions policy). Compose service `frontend` on port 3000.
- VERIFIED HERE: `tsc` clean, `vite build` OK, 16 vitest tests pass (claims decoding, single-flight refresh, 401 handling, route protection, customer vs staff overview); screenshots of sign-in and overview (desktop and mobile) reviewed against stubbed API.
- NOT VERIFIED (sandbox has no Docker daemon): the nginx config, the frontend image build, and the live end-to-end flow through the real services. Owner to run `docker compose up --build` and sign in at http://localhost:3000.
- Known/next: audit IP is the gateway's address until services trust `X-Forwarded-For` (Phase 8 hardening); `UserPaymentResponse` returns the recipient's balance to the sender (privacy defect, fix in 7.2); services still publish host ports in dev compose (lock down in Phase 8).
- Next: 7.2 customer portal (transfer with idempotency key, deposit, transaction history, structured JSON history endpoint in payment-service).
- 7.1 run-through findings (owner, Docker Desktop): images needed fixes for flaky downloads and test compilation (done); services stayed `Created` after a start error (suspected host-port conflict, e.g. 8080/3307 already used on the owner's PC). Fix: backend services and MySQL no longer publish host ports; only the gateway (3000) is exposed, which matches the security design. Kafka consumer group is now `notification-service` (the listener id had silently become the group id).


## Phase 7.2 — Customer portal (branch `transformation/phase-7-2-customer-portal`) — owner verified
- Frontend: Send money (payee check → review → send; one Idempotency-Key per logical payment, reused on "Check again"; timeout/5xx = "confirming, do not send again"), Add funds (sandbox deposit, labelled simulated), Activity (history, status badges, polls while non-terminal), Overview shows customer ID + quick actions.
- Backend: recipient balance no longer returned to the sender (payment-service + user-service); `GET /payments/user/{id}` structured history (own-only, newest first, max 100); `GET /users/{id}/payee` returns masked name only.
- Sandbox results: frontend `npm test` 35/35, `tsc -b` clean, `vite build` OK. Java NOT compiled in sandbox (no Maven Central): owner must run `mvn clean test` in payment-service and user-service.
- Known: payee lookup lets any customer confirm whether an ID exists (masked name only); rate-limited at the gateway.

## Phase 7.2b — UI redesign + funding guard (branch `transformation/phase-7-2b-ui-and-funding-guard`) — owner verified
- Owner verified 7.2 (Activity works, tests green). Owner raised: self-funding is wrong → fixed per ADR-022 (V6 migration, endpoint permission, test). Add-funds page removed.
- Full visual redesign per ADR-023. Sandbox: `npm test` 40/40, `tsc -b` clean, `vite build` OK, screenshots checked at desktop and mobile widths with mocked APIs (not against the live stack). Java not compiled in sandbox.
- Consequence: no way to credit accounts until the funding workflow (maker-checker) exists. Next: 7.3 admin portal (create staff users, roles, audit) + funding requests/approval.

## Phase 7.3 — Admin portal (branch `transformation/phase-7-3-admin-portal`) — owner verified
- Phase 7.2/7.2b verified and merged (PR #16).
- Frontend only (auth-service admin API already existed): Users (list, create staff user with generated temporary password, roles via role picker, deactivate/reactivate, unlock, reset password, self-protection in UI mirrored by server rules) and Audit log (filters actor/action/outcome, paging). Pages show "Not available" and make no admin call without the permission; the server still enforces every permission.
- CUSTOMER is not offered as a staff role (customers self-register).
- Sandbox: `npm test` 46/46, `tsc -b` clean, `vite build` OK, screenshot checked with mocked API. Not run against the live stack.
- Next: 7.4 funding requests (maker-checker) + approvals/operations pages (payments lookup, reversal approvals, retry) — backend for funding needs user-service work.

## Phase 7.3 merged (PR #17, owner verified) · Phase 7.4a — Operations pages (branch `transformation/phase-7-4-operations`) — owner verified
- Owner findings from 7.3: audit filter text invisible (OS dark mode drew white text on the light input; fixed with explicit input colour and `color-scheme: light`); Auditor/Finance Approver had no pages (operations pages were not built yet).
- New: Payments (lookup by reference, history timeline, request reversal, retry after manual review), Approvals (maker-checker queue; maker cannot decide own request, reject needs a note; server enforces), Reconciliation (ledger integrity + payments-vs-ledger runs, findings). Nav shows items by permission (any-of supported).
- Sandbox: `npm test` 53/53, `tsc -b` clean, `vite build` OK. Frontend only; no Java changed. Not run on the live stack.
- Next 7.4b: funding by approval (user-service backend + UI) — the only way to credit accounts.

## Phase 7.4a merged (PR #18, owner verified) · Phase 7.4b — Funding by approval (branch `transformation/phase-7-4b-funding`) — owner verified
- Backend (user-service): `FundingRequest` entity/repository (conditional-UPDATE decision), `FundingService`, `FundingController`, 403 handler; auth-service migration V7 grants FUNDING_REQUEST (operator, finance approver) and FUNDING_APPROVE (finance approver); config `securepay.funding.max-amount` / `expiry-hours`.
- Frontend: Operations → Funding (request form, status filters, approve/reject, "Confirm credit" retry).
- Tests written, NOT run (no Maven Central in sandbox): `FundingServiceTest` (8), `FundingSecurityTest` (4). Frontend: `npm test` 58/58, `tsc -b` clean, `vite build` OK.
- Staff must sign in again to get the new permissions. This is now the only way to credit an account.
- Next: Phase 7.5 configuration/maker-checker UI for config-service, then Phase 8 (one-click scripts, monitoring, CI, least-privilege DB users).

## Phase 7.4b merged (PR #19, owner verified) · Phase 7.4c — Ledger statement (branch `transformation/phase-7-4c-statement`) — owner verified
- Owner finding: staff funding did not appear in the customer's Activity (Activity only listed payment sagas). Fix: ledger-backed statement. New ledger endpoint `GET /ledger/accounts/{id}/statement`, user-service `GET /users/{id}/statement` (own-only or LEDGER_READ_ANY), Activity now has Statement (default, all ledger entries) and Payment status tabs; Overview "Recent activity" reads the statement.
- Owner finding: IntelliJ could not connect to MySQL on 3307: host port was deliberately unpublished (only 3000 is). Added `docker-compose.dev-db.yml` (loopback-only 127.0.0.1:3307, dev inspection).
- Tests written, NOT run (no Maven in sandbox): ledger `StatementControllerTest` (2), user-service `BalanceServiceTest` + `UserSecurityTest` additions. Frontend 60/60, `tsc -b` clean, `vite build` OK.
- Known issue (Phase 8): MySQL root password is the literal `securepay` in docker-compose.yml and services connect as root; move to `.env` and least-privilege per-service DB users.

## Phase 7.4c merged (PR #20, owner verified) · Phase 7.5 — Configuration screen (branch `transformation/phase-7-5-config-ui`) — owner verified
- Frontend only over the existing config-service API: Administration → Configuration (parameters by module, propose change, per-parameter history, change-request queue with approve/reject; maker cannot decide own change; reject needs a note). Roles: admin proposes, finance approver decides, others read.
- Sandbox: `npm test` 64/64, `tsc -b` clean, `vite build` OK. No Java changed.
- Owner IntelliJ "Connection refused" on localhost:3307: most likely `localhost` resolving to IPv6 `::1` while Docker publishes on `127.0.0.1` only. Use host `127.0.0.1`; confirm with `docker compose port mysql 3306`.
- Next: Phase 8 (one-click scripts, health checks, monitoring, CI, least-privilege DB users, forwarded headers).
- 7.5 owner run: Configuration list returned 404. Cause: gateway had no route for exactly `/api/config` (the regex needed a trailing path). Fixed with an exact-match location in `frontend/nginx.conf` (not verifiable in the sandbox: no nginx; owner must rebuild the frontend image).
- Dev DB port still not published after `up -d mysql` (`port` printed `:0`, container "Started" not "Recreated"); diagnosing with `--force-recreate` + `docker port securepay-mysql`.
- 7.5 owner feedback: customers must be told why a payment did not go through. Done: payment-service refusals now have stable codes; FAILED replies carry `failureCode` and a customer-safe message (previously raw ledger text with internal account IDs); user-service `PaymentClient` previously turned every 4xx from payment-service into a 503 "may still complete" (hiding definite refusals), now passes definite refusals through (`PaymentRefusedException`) and keeps timeouts/5xx as unknown outcomes. Frontend: accessible dialog on the Send page explaining insufficient balance, above/below limit, payments paused, unknown recipient, etc.
- Tests written, NOT run (no Maven in sandbox): `PaymentClientTest` (4), `TransactionSagaServiceTest` updates (codes, friendly FAILED message). Frontend 67/67, `tsc -b` clean, `vite build` OK.
- Dev DB port: root cause was MySQL being attached only to an `internal: true` network (Docker never publishes ports there); override now adds a `devdb` bridge for MySQL only. Needs owner verification.

## Phase 7.5 merged (PR #21, owner verified) · Phase 8.1 — One-click startup and secrets (branch `transformation/phase-8-1-startup-and-secrets`) — owner verified
- Added `build-and-run`, `stop-all`, `rebuild`, `reset-environment` (.bat and .sh) wrapping `scripts/securepay.ps1` / `scripts/securepay.sh`. They check Docker, generate missing secrets into `.env`, run `docker compose up -d --build --wait`, check the gateway, and print the URL and admin user. Stop keeps data; reset needs typing RESET (or `-Force`).
- Least-privilege DB users via `db-init` (ADR-025); root password literal removed from compose; per-service healthchecks; frontend waits for healthy backends. `.gitattributes` fixes line endings (LF `.sh`/SQL, CRLF `.bat`/`.ps1`).
- Sandbox verification: compose YAML parses; both launchers exercised against a fake `docker` (fresh `.env` generation and lengths, idempotent rerun, BOM/CRLF `.env` normalised, legacy volume keeps `securepay` root, reset rotates it, stop keeps volumes, gateway check). NOT run against real Docker/MySQL: db-init, healthchecks and the real startup are unverified.
- Owner step: existing `.env` is kept; missing DB passwords are generated. With an existing database volume the first run creates the new DB users using the legacy root password. Verify the app works after `build-and-run.bat`.
- Next: monitoring (actuator/metrics), CI (GitHub Actions), forwarded-header trust for audit IPs.

## Phase 8.1 merged (PR #22, owner verified) · Phase 8.2 — CI (branch `transformation/phase-8-2-ci`) — NOT YET VERIFIED
- Added `.github/workflows/ci.yml`: `mvn verify` per backend service (matrix of 6, Testcontainers works on GitHub runners), frontend `npm ci` + test + build, then compose config validation (throwaway secrets) and a Docker build of all 7 images.
- Sandbox: workflow YAML parses; it has never run on GitHub. First run happens when the PR is opened; any failure there is real information (the owner runs `mvn clean test` locally, but CI is a clean environment).
- Next 8.3: actuator health/metrics on all services, Prometheus + Grafana, forwarded-header trust for audit IPs.

## Phase 8.2 merged (PR #23, CI green) · Phase 8.3 — Observability (branch `transformation/phase-8-3-observability`) — NOT YET VERIFIED by owner
- All 6 services: actuator + Prometheus registry, management port 8081 (ADR-026), healthchecks use real `/actuator/health`. Compose adds Prometheus and Grafana (`http://localhost:3001`, user `admin`, password `GRAFANA_ADMIN_PASSWORD` in `.env`, generated by the launchers) with a provisioned dashboard. auth-service now trusts `X-Forwarded-For`.
- Sandbox: YAML/JSON parse; launchers (bash and pwsh, fake docker) generate the Grafana secret and print the URL. Java NOT compiled and nothing run against real Docker. CI will compile and test on the PR.
- Owner checks: `build-and-run.bat` is healthy; Grafana loads and panels show data after some traffic; `docker exec securepay-auth-service wget -qO- http://127.0.0.1:8081/actuator/prometheus | head` works; `http://localhost:3000/actuator/health` must NOT be reachable.
- Next: Phase 9 (integration/performance tests, security review, README cleanup), or a custom payment counter first.

## Phase 8.3 merged (PR #24, owner verified) · Phase 9.1 — End-to-end tests (branch `transformation/phase-9-1-e2e`) — NOT YET VERIFIED
- New `e2e/` (Node 20 built-in test runner, no dependencies) drives the live stack through the gateway: backend access control (anonymous, cross-customer, self-credit, staff limits, management port not exposed), maker-checker funding (credit exactly once, second approval refused), idempotent payment replay, refusals move no money, 12 parallel payments cannot overspend (non-negative balance, conservation of 1000.00), statement, both reconciliations OK, audit trail present.
- CI gets an `e2e` job that starts the whole stack with a throwaway `.env` and runs the suite. Run locally: `cd e2e; $env:E2E_ADMIN_PASSWORD='<from .env>'; npm test` (best on a fresh stack).
- Written from reading the code; syntax-checked only. The first CI run is the real test; some assertions may need correcting to match actual responses.
- Security review items agreed with owner (to do next): refresh token into HttpOnly cookie, optional HTTPS/HSTS at the gateway, check logs never contain bodies/tokens, remaining known issues list.

## Phase 9.2/9.1 merged (PR #25 e2e green on owner machine and CI, PR #26 README) · Phase 9.3 — Refresh token cookie (branch `transformation/phase-9-3-refresh-cookie`) — NOT YET VERIFIED
- auth-service: `RefreshCookie`, login/refresh/logout use the HttpOnly SameSite=Strict cookie, body no longer has `refreshToken`, CSRF header required on refresh/logout, `auth.cookie.secure`. `AuthFlowIntegrationTest` rewritten for cookies (+2 tests). Frontend: session no longer stores the token; `npm test` 68/68, `tsc -b` and `vite build` clean. e2e: new "session tokens" test through the gateway.
- Java NOT compiled in the sandbox; CI and `mvn clean test` in auth-service are the check. Existing signed-in browsers must sign in again once.
- Open: burst of 12 parallel payments showed 8 dropped connections in the owner's run (money stayed correct); waiting for logs to diagnose.

## Phase 9.3 merged (PR #27, owner verified, CI green) · Phase 9.4 — Security review (branch `transformation/phase-9-4-security-review`) — NOT YET VERIFIED
- `SECURITY_REVIEW.md` (checked / fixed / open). Fixes: react-router 6 -> 7.18.7 (0 production npm advisories; sandbox `npm test` 68/68, `tsc -b`, `vite build` pass), non-root Java containers + `no-new-privileges` + `cap_drop: ALL`, user-service `show-sql` off, nginx `server_tokens off`, Dependabot, CI `npm audit` gate.
- Needs a real run: containers starting as non-root with dropped capabilities (CI `e2e` job and owner `rebuild.bat`).
- Still open: burst-drop diagnosis (logs requested), HTTPS mode, 10-minute token window after deactivation.

## Phase 9.4 merged (PR #28, CI green incl. e2e with non-root containers) · Phase 9.5 — Load test (branch `transformation/phase-9-5-load-test`) — NOT YET VERIFIED
- `loadtest/`: reusable Node load test (spread + hot-account phases, p50/p95/p99, outcome classes, money conservation, non-negative balances, both reconciliations, JSON results). CI runs a small smoke version after the e2e suite.
- Sandbox: logic exercised against an in-memory mock gateway only (incl. dropped connections retried with the same key); never run against the real stack yet.
- Dependabot: Spring Boot 3 -> 4 PRs #31-#34 closed; major Spring Boot bumps now ignored.
- Open: cause of the dropped connections in the burst; HTTPS mode; token window after deactivation.

## Phase 9.5 merged (PR #42, CI green) · Phase 9.6 — Spring Boot 3.5.16 (branch `transformation/phase-9-6-spring-boot-3-5`) — NOT YET VERIFIED
- All six poms 3.1.6 -> 3.5.16. Upgrade exposed a defect: unknown path / wrong method / malformed JSON returned 500 (catch-all handlers). Added 4xx mapping in all six exception handlers; new `AuthFlowIntegrationTest.clientMistakesAreFourHundredsNotFiveHundreds`.
- Java NOT compiled in the sandbox; CI (all six services + e2e + load smoke) is the check. Dependabot PRs #43-#48 are superseded by this branch.
- Open: load test results from the owner, burst-drop diagnosis, HTTPS mode, 10-minute token window, TypeScript 7 bump (#49, failing).

## Phase 9.6 merged (PR #50, CI green; Dependabot queue cleared) · Phase 9.7 — Optional HTTPS mode (branch `transformation/phase-9-7-https-mode`) — NOT YET VERIFIED
- `docker-compose.https.yml`, nginx `listen.conf`/`hsts.conf` includes, launcher flags `-Https`/`-Http` (`--https`/`--http`), `.https` marker. CI gets a `gateway over HTTPS` job (health, HSTS, CSP, 301 redirect, `Secure; HttpOnly` cookie).
- Sandbox: both launchers exercised against a fake docker (mode flags, marker file, COMPOSE_FILE for up/stop); nginx and TLS never run here. Found and fixed: `Remove-Item` needs `-Force` for the marker. The CI job is the real check.
- Open: load-test numbers and burst-drop diagnosis (owner), 10-minute token window after deactivation, Kafka without authentication, user-service Flyway migration.

## Phase 9.7 merged (PR #51, CI green incl. HTTPS job) · Phase 9.8 — Diagnostics for service-to-service failures (branch `transformation/phase-9-8-client-diagnostics`) — NOT YET VERIFIED
- Owner's first load-test run failed in setup: `POST /auth/register` -> 503 PROFILE_SERVICE_UNAVAILABLE while all containers were healthy and neither service logged anything. Cause unknown: `UserProfileClient` swallowed the exception. Now logs exception type/message (never the body). Load test retries a 503 during setup and prints it.
- Needs: owner rebuilds auth-service, reruns the load test, and pastes `docker compose logs auth-service` if it recurs.

## Phase 9.8 merged (PR #52, CI green; owner reran the load test: all checks passed) · Phase 9.9 — Latency histograms (branch `transformation/phase-9-9-latency-histograms`) — NOT YET VERIFIED
- Owner's review point: percentile histograms were not enabled, so `http_server_requests_seconds_bucket` did not exist and the dashboard's p95 panel showed no data (my bug). All six services now publish the histogram (bounded 5 ms to 30 s); dashboard gains p50/p95/p99 and payment-latency panels; CI asserts bucket series exist after the e2e traffic.
- Owner check: after `rebuild.bat`, send a few payments, open Grafana (http://localhost:3001), the latency panels should fill within about a minute.

## Phase 9.9 (PR #53, latency histograms) · Phase 9.10 — First load-test numbers and a latency report (branch `transformation/phase-9-10-latency-report`)
- Owner's first complete spread run (8 customers, target 10/s, 30 s): 154 sent (the 20-in-flight cap throttled the sender), 154 completed, 0 refused/unknown/throttled/dropped; throughput 4.6/s; latency p50 3.0 s, p95 9.9 s, p99 10.6 s, max 10.8 s. Correct but slow, and the tail is near the 10 s service-to-service read timeout.
- Hypothesis (NOT yet measured): every ledger call uses HTTP Basic with BCrypt verification, several calls per payment, which would cap throughput near the observed rate. Added `loadtest/latency-report.mjs` to measure per-endpoint latency from Prometheus. If ledger endpoints that are cheap by nature show ~100 ms means, replace BCrypt for the machine credential with a constant-time comparison of a high-entropy secret (human passwords stay BCrypt).

## 9.11 Fast service-to-service credential (ledger)
- Latency report (15m, load test): trivial ledger calls cost ~240 ms mean (`GET /ledger/accounts/{id}`, `POST /ledger/accounts`), login 81 ms -> per-call BCrypt on the HTTP Basic machine credential confirmed as the dominant fixed cost. Before: spread p50 3183 ms / p99 8924 ms, 4.77/s; hot account 7.05/s.
- Change: `MachineSecretEncoder` (SHA-256 + constant-time compare) replaces BCrypt for the generated high-entropy ledger credential only. Human passwords unchanged (BCrypt in auth-service).
- Tests: `MachineSecretEncoderTest` added; CI is the verification (sandbox cannot build Java). Re-run load test + latency report to measure gain.

## 9.11 measured (owner, after rebuild) · Phase 10.1 — Customer funding requests (branch `transformation/phase-10-1-customer-funding`) — NOT YET VERIFIED
- Measured gain from 9.11: ledger GET/POST accounts 240 ms -> 15-19 ms; spread p50 3183 -> 576 ms (p99 8924 -> 5705); hot account 7.05 -> 28.6/s; all invariants passed. Remaining tail p95 ~5 s, one 30 s max, 2 dropped connections retried (cause still undiagnosed; logs needed).
- Owner decisions: leave git history and Claude authorship as is (no rewrite); no co-author trailers on new commits.
- Phase 10 plan: 10.1 customers can request funds for their own account (this unit); 10.2 notifications: funding and security events through the outbox, in-app inbox plus SMTP email (off by default) with a local mail catcher.
- 10.1 change: permission `FUNDING_REQUEST_OWN` for CUSTOMER (auth V8). `POST/GET /users/me/funding-requests`: customer id comes from the token (`cid`), never the body; per-request cap `securepay.funding.customer-max-amount` (100000.00) and open-request cap `customer-max-pending` (3). Existing maker-checker unchanged: staff with FUNDING_APPROVE decide, credit posts once via ledger reference. Customer view hides staff names. Frontend page **Add money** (`/add-money`).
- Tests written: FundingServiceTest (+3), FundingSecurityTest (+3), frontend `addmoney.test.tsx` (3), e2e test (customer request, isolation, cannot approve, rejected credits nothing). Frontend: tsc clean, vitest 71/71 in the sandbox. Java NOT compiled here; CI is the check.
- Existing customers must sign in again to receive the new permission.
- Pending: 10.2 notifications. Known: pending cap is a soft limit (count then insert, no lock).

## Phase 10.1 merged (PR #61, CI 10/10 incl. e2e) · Phase 10.2a — Email delivery for payment notifications (branch `transformation/phase-10-2a-email-delivery`) — NOT YET VERIFIED
- Gap found: notification-service only stored an in-app inbox; no email existed, and funding/security events produce no notifications (user-service has no Kafka/outbox).
- 10.2a: payment notifications are also emailed. `notifications` gains email_status (NONE/PENDING/SENT/FAILED/SKIPPED), attempts, next-attempt, sent-at, last-error (V3). `EmailDispatcher` (scheduled, separate from the Kafka handler) sends PENDING rows with exponential backoff (8 attempts max) and records the outcome; at-least-once, never blocks event processing. Recipient address comes from user-service `GET /internal/profiles/{id}/contact` (X-Internal-Secret, constant-time), so no PII travels in events. Mail text = notification text only (no balances/account numbers); addresses are never logged. Mail health indicator disabled so an SMTP outage cannot mark the service unhealthy.
- Config: app default `NOTIFICATION_EMAIL_ENABLED=false`; docker-compose default true with `SMTP_HOST=mailpit` (Mailpit v1.21.8, UI http://localhost:8025 loopback only, delivers nowhere). Real SMTP via `.env` (see `.env.example`).
- Tests written: EmailDispatcherTest (4), PaymentEventHandlerEmailTest (2), InternalProfileContactTest (2), e2e (receiver gets a "payment completed" mail via Mailpit API, no balance text). Java NOT compiled in the sandbox; CI is the check.
- Pending: 10.2b funding/security events (needs an outbox + Kafka producer in user-service and auth-service, or a justified alternative), inbox UI for customers.

## Phase 10.2a merged (PR #62, CI 10/10; e2e 17 pass / 0 skipped incl. the Mailpit email test) · Phase 10.2b — Funding notifications via outbox (branch `transformation/phase-10-2b-funding-notifications`) — NOT YET VERIFIED
- user-service now has a transactional outbox (`outbox_events`, Hibernate-managed like the rest of user-service) and a scheduled `OutboxPublisher` to topic `account.events` (acks=all, idempotent producer, ordered, stops at first failure). `AccountEvents.recordFunding` writes deterministic event ids (`funding-{id}-{TYPE}`), payload = ids + amount + note only (no PII).
- `FundingService`: the customer request, the rejection, and the credit each commit with their event in one transaction (TransactionTemplate). FUNDING_CREDITED is recorded only by the call that wins the APPROVED->POSTED update (retries emit nothing). A lost decision is handled outside the transaction so EXPIRED marking is not rolled back.
- notification-service consumes `account.events` (`AccountEventHandler`, idempotent via processed_events, DLT `account.events.DLT`): inbox message + queued email for FUNDING_REQUESTED, FUNDING_CREDITED, FUNDING_REJECTED. Approval itself is not notified; "credited" is, once the ledger posting is confirmed. user-service now waits for Kafka in compose.
- Tests written: FundingServiceTest (+3, constructor updated), AccountEventsTest, AccountEventHandlerTest (4), e2e (requested + rejected emails arrive in Mailpit). Java NOT compiled in the sandbox; CI is the check.
- Pending: 10.2c security events from auth-service (deactivation, password change), inbox bell in the web UI. Known: user-service still has no Flyway (outbox table created by Hibernate).

## Phase 10.2b merged (PR #63, CI 10/10; e2e 18 pass) · Phase 10.2c-1 — Email ownership verification (branch `transformation/phase-10-2c-email-verification`) — NOT YET VERIFIED
- Owner concern: nothing proved a user owns the email they register with, so account mail could reach the wrong person.
- Fix: auth-service V9 adds `auth_users.email_verified_at` and `email_verification_tokens` (SHA-256 hash only, single-use via conditional UPDATE, 24 h expiry, resend throttled to 1/min). New: `POST /auth/verify-email` (public, same refusal for any bad token), `POST /auth/resend-verification`, `/auth/me` returns `emailVerified`. Link is mailed at registration and admin user creation (best effort; failures never block). Auth-service sends this mail itself (token never goes through Kafka).
- notification-service now looks up recipients from auth-service (`GET /internal/users/by-customer/{cid}/contact`, internal secret, not routed by the gateway); an unverified address comes back with no email and the notification is SKIPPED, never mailed. The user-service contact endpoint added in 10.2a was removed.
- Frontend: public `/verify-email` page and a "Confirm your email" banner with resend. README documents sending real mail (SMTP settings) and the confirmation rule.
- Tests written: EmailVerificationServiceTest (5), InternalContactControllerTest (2), EmailDispatcherTest (+1), frontend verifyemail.test.tsx (4; 75/75 pass, tsc clean in sandbox), e2e (customers confirm via Mailpit; an unconfirmed address gets no mail; link works once). Java NOT compiled in the sandbox; CI is the check.
- Existing users stay unconfirmed until they use a link (use "Send a new link"). Pending: 10.2c-2 security events (deactivation, password change) via auth-service outbox + inbox bell.
- CI finding on 10.2c-1 (real bug, not a flaky test): the notification consumer auto-created `account.events` with 1 partition before user-service raised it to 3; a consumer only sees new partitions at its next metadata refresh (5 min), so some customers' events were not consumed for minutes. Fix: notification-service declares the topic with 3 partitions (same as user-service) and consumers refresh metadata every 30 s.

## Phase 10.2c-1 merged (PR #64, CI 10/10; e2e 19 pass) · Phase 10.2c-2 — Security notifications and the customer inbox (branch `transformation/phase-10-2c-security-events`) — NOT YET VERIFIED
- auth-service now has a transactional outbox (Flyway V10, `OutboxPublisher` to `account.events`, same pattern as user-service). `SecurityEvents` records SECURITY_PASSWORD_CHANGED / PASSWORD_RESET / ACCOUNT_DEACTIVATED / ACCOUNT_ACTIVATED inside the change's transaction (password change wrapped in a TransactionTemplate so the failed-attempt audit row is not rolled back); only users with a banking profile; payload = ids + type only.
- notification-service turns them into inbox messages and emails (confirmed addresses only); amount is required only for FUNDING_* events. user-service and auth-service OutboxPublisher: last_error is truncated to 250 chars (column is VARCHAR(255)); this fixes a latent overflow in the user-service copy from 10.2b.
- Frontend: new **Notifications** page (`/notifications`, permission NOTIFICATION_READ_OWN, uses the existing ownership-checked `GET /notifications/{customerId}`). No read/unread state yet, so no bell badge.
- Tests written: SecurityEventsTest (3), AccountEventHandlerTest (+2), frontend notifications.test.tsx (3; 78/78 pass, tsc clean in sandbox), e2e (password change reaches inbox and Mailpit). Auth integration test runs with outbox.enabled=false (no broker). Java NOT compiled in the sandbox; CI is the check.
- Pending: read/unread tracking and a bell with count; admin-deactivation e2e; then Phase 10 wrap-up.

## Phase 10.2c-2 merged (PR #65, CI 10/10; e2e 20 pass) · Phase 10.3 — Unread tracking and notification bell (branch `transformation/phase-10-3-unread-bell`) — NOT YET VERIFIED
- notification-service V4 adds `read_at`. New owner-only endpoints (NOTIFICATION_READ_OWN + ownership): `GET /notifications/{cid}/unread-count`, `POST /notifications/{cid}/read-all`, `POST /notifications/{cid}/{id}/read`; marking uses conditional UPDATEs scoped to the owner's unread rows (repeat = no-op, cannot touch another user's rows). The list now includes `read`.
- Frontend: bell with unread badge in the top bar (30 s poll while the tab is visible, plus an immediate refresh when the inbox changes), unread rows highlighted, "Mark all as read" and per-item "Mark as read". Reading the page does not auto-mark.
- Tests written: NotificationSecurityTest (+1 covering 401/403/ownership), frontend notifications (+1) and notificationbell (3) (82/82 pass, tsc clean in sandbox), e2e (unread count, other customers refused, read-all). Java NOT compiled in the sandbox; CI is the check.
- Next: remaining security-review items (access-token window after deactivation, Kafka auth, user-service Flyway).

## Phase 10.3 merged (PR #66, CI 10/10; e2e 20 pass) · Phase 10.4 — Access-token cutoff at deactivation (branch `transformation/phase-10-4-session-check`) — NOT YET VERIFIED
- auth-service `GET /auth/session-check` (204 if the token's user is ACTIVE, else 401). nginx gateway uses `auth_request` on all protected routes (admin, users, payments, config, notifications, reconciliation, change-password/me/resend-verification) with a 5 s cache of successes keyed by the Authorization header. Window after deactivation: 10 min -> about 5 s. Fail-closed if auth-service is unreachable.
- Tests written: SessionCheckTest, e2e "deactivating an account cuts off its existing access token within seconds". Java/nginx NOT run in the sandbox; CI (nginx -t via image/https-gateway jobs, e2e) is the check.
- Next: user-service Flyway baseline, then Kafka authentication.

## Phase 10.4 merged (PR #67, CI 10/10; e2e 21 pass) · Phase 10.5 — user-service Flyway (branch `transformation/phase-10-5-user-flyway`) — NOT YET VERIFIED
- 10.4 CI findings (real bugs, fixed): nginx variables are shared with the auth_request subrequest, so reusing `$up` sent real requests to auth-service (404s) — the session check now uses `$session_up`; `$rest` copies the regex capture. Flaky notifications test given a 5 s timeout.
- user-service: Flyway added, `V1__baseline.sql` mirrors the Hibernate-created tables (users + users_seq, funding_requests, outbox_events); `baseline-on-migrate` adopts existing databases as version 1 (V1 is skipped there); `ddl-auto: validate`. If validate rejects the fresh-database schema, CI (e2e starts an empty DB) will show it.
- Next: Kafka authentication.

## Phase 10.5 merged (PR #68, CI 10/10; e2e 21 pass; fresh DB passed `ddl-auto: validate`) · Phase 10.6 — Kafka authentication and ACLs (branch `transformation/phase-10-6-kafka-auth`) — VERIFIED: merged (PR #69, CI 10/10, e2e 21 pass)
- CI finding: a consumer asking for a not-yet-existing topic triggers broker auto-create, which needs Create permission, so notification's consumer got TOPIC_AUTHORIZATION_FAILED. Fix: broker `auto.create.topics.enable=false` and consumer `allow.auto.create.topics=false`; owners declare their topics.
- Broker: listener `BROKER` = SASL_PLAINTEXT/PLAIN, StandardAuthorizer, `allow.everyone.if.no.acl.found=false`, super users `admin` and `ANONYMOUS` (the latter only because the internal KRaft controller listener is plaintext and not reachable from outside the network).
- Credentials: `KAFKA_{ADMIN,USER,AUTH,PAYMENT,NOTIFICATION}_PASSWORD`, generated by the launchers into `.env` (added to CI throwaway env and `.env.example`). Services receive them as `SPRING_KAFKA_PROPERTIES_*` env vars; application.yml defaults stay PLAINTEXT so Testcontainers tests are unchanged.
- `kafka-init` one-shot job (`kafka/init-acls.sh`) applies least-privilege ACLs; every Kafka-using service now waits for it (`service_completed_successfully`). Healthcheck signs in as admin.
- Compose validated for all three override combinations; the broker itself was NOT run in the sandbox. CI e2e is the real check. After merge existing installs get new secrets appended to `.env` on the next `build-and-run`/`rebuild`.
- Open: encryption (SASL_SSL).

## Phase 10.6 merged (PR #69) and follow-ups #70–#72 merged · Phase 10.7 — Sign in with Google (branch `transformation/phase-10-7-google-signin`) — NOT YET VERIFIED
- auth-service: V11 `google_sub` (unique); `GoogleIdentityVerifier` (signature via Google JWKS, expiry, issuer, audience = our client id, `email_verified`); `GoogleAuthService` (find by sub; new users get a verified CUSTOMER account after supplying a phone; no automatic linking to an existing email); `POST /auth/google`, `GET /auth/google/config` (public; enabled only when `GOOGLE_CLIENT_ID` is set). nginx public regex extended.
- Frontend: `GoogleSignIn` component on Login and Register (Google Identity Services button, phone prompt on first use).
- Tests: GoogleIdentityVerifierTest (local RSA key standing in for Google), GoogleAuthServiceTest, googlesignin.test.tsx, an e2e check (disabled by default). Frontend 84/84 and tsc clean in the sandbox; Java NOT compiled here, CI is the check. The real Google login needs a client id and a manual try.
- Next: account linking from settings (explicit, after password sign-in), then the reconciliation scope and immutability work.

## Phase 10.7 merged (PR #73, CI 10/10; e2e 22 pass) · Phase 10.8 — Staff work bell with deep links (branch `transformation/phase-10-8-staff-work-bell`) — NOT YET VERIFIED
- Frontend only. `WorkBell` (staff, shown when the user holds FUNDING_APPROVE / PAYMENT_REVERSE_APPROVE / CONFIG_APPROVE) lists what waits for THIS person: pending money requests, unconfirmed credits, pending payment approvals, pending setting changes. Computed from the existing lists (server permissions apply), excludes requests the person filed. Polls every 30 s, refreshes on navigation.
- Deep links `?open=ID&status=X` on Funding, Approvals and Configuration open that request's Review panel, switch to the right tab and scroll to it. Decisions still go through the existing endpoints (same permissions, audit, different-person rule).
- Tests: workbell.test.tsx (3); frontend 87/87 and tsc clean in sandbox.
- Next (10.9): e-mail to approvers when a new request arrives (funding first: event exists; payment approvals and config changes need new events from their services).

## Phase 10.8 merged (PR #74, CI 10/10) · Phase 10.9 — E-mail to approvers for new money requests (branch `transformation/phase-10-9-approver-email`) — NOT YET VERIFIED
- auth-service: `GET /internal/approvers?permission=&excludeUserId=` (internal secret, fail-closed; allow-list FUNDING_APPROVE / PAYMENT_REVERSE_APPROVE / CONFIG_APPROVE; active users with a confirmed email only).
- user-service: FUNDING_REQUESTED carries `actorId` (requester's user id, no name).
- notification-service: V5 `staff_alerts`; `AccountEventHandler` queues one alert per FUNDING_REQUESTED in the same transaction; `StaffAlertDispatcher` sends ONE mail with approvers in Bcc (retry with backoff, SKIPPED when nobody has a confirmed address). The mail has the amount and a link `/ops/funding?open=ID&status=PENDING`, no balances or account numbers; addresses never logged.
- Scope: customer-filed requests only (the staff-filed path emits no event; a staff-specific event type is a possible follow-up). Payment approvals and setting changes need new events from payment-service and config-service.
- Tests: InternalApproversControllerTest, StaffAlertDispatcherTest, AccountEventHandlerTest (+2), FundingServiceTest updated. Java NOT compiled in the sandbox; CI is the check. No e2e assertion for this mail (needs an approver with a confirmed address).

## Phase 10.9 merged (PR #75, CI 10/10; e2e 22 pass) · Phase 10.10 — Payment-side evidence is append-only in the database (branch `transformation/phase-10-10-payment-immutability`) — NOT YET VERIFIED
- payment-service V7: BEFORE UPDATE / BEFORE DELETE triggers on `saga_events`, `payment_recon_runs`, `payment_recon_findings` (same approach as the ledger journals). The application already only inserted; the database now enforces it.
- Tests: new `PaymentEvidenceImmutabilityIntegrationTest` (real MySQL); the four existing payment integration tests start MySQL with `--log-bin-trust-function-creators=1` so a non-SUPER user can create triggers (as the ledger test and docker-compose already do).
- Not changed: `transactions` and `approval_requests` stay mutable by design (state transitions). Per-account scoping of reconciliation endpoints is still open.
- Java NOT compiled in the sandbox; CI is the check.
