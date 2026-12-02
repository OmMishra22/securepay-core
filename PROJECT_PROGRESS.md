# PROJECT_PROGRESS

**Current phase:** Phase 1, unit 1.1 (ledger-service double-entry core) WRITTEN, Spring layer UNVERIFIED. Units 1.2-1.4 pending.
**Baseline:** git tag `baseline-pre-transformation` (commit 8fe3922).
**Last updated:** 2026-12-01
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
- notification-service (internal): `POST /notifications`, `GET /notifications/{userId}`.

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

## Plan
**Phase 1 remaining**
- 1.2 payment-service + user-service: BigDecimal everywhere, `@Valid` DTOs, call `/ledger/journals` (one atomic transfer instead of debit then credit), remove 0.0 fallbacks, drop `users.balance`, deposits via journal with deterministic reference, fix hardcoded payment URL/creds.
- 1.3 Idempotency-Key header + request fingerprint + unique (client, key) in payment-service.
- 1.4 End-to-end invariant tests across services.
**Phase 2** persistent saga (full state set, step history, recovery worker, unknown-outcome handling). Then Phases 3-9 per project instructions.

## Blockers / needs from owner
1. Build/test runs on the OWNER's machine (Windows, Docker + Maven OK); the Claude sandbox cannot reach Maven Central or Docker. Owner runs `mvn -B test` in `ledger-service` and pastes output. Integration test renamed from `*IT` (not picked up by surefire; it was skipped) to `PostingServiceIntegrationTest`. Do not start unit 1.2 until it passes.
- 2026-12-02 run: integration test could not start (Testcontainers 1.18 vs Docker Engine 29 API minimum 1.44, "Status 400" empty body). Fix: `ledger-service/src/test/resources/docker-java.properties` with `api.version=1.44`; proper fix is Testcontainers >= 1.21.4 with the Boot upgrade. Awaiting re-run.

## Next recommended task
Run `mvn test` in `ledger-service` on a machine with Maven + Docker and fix failures (1.1 verification). Then unit 1.2. In the Claude sandbox, only pure-Java logic can be verified until Maven Central is allowed.
