# PROJECT_PROGRESS

**Current phase:** 0 (audit) complete. Phase 1 not started.
**Baseline:** git tag `baseline-pre-transformation` (commit 8fe3922).
**Last updated:** 2026-11-30

## Completed
- Phase 0 static audit of all 4 services (no frontend, no tests, no embedded ZIPs exist in this repo; this repo is the canonical source).

## Verification status (honest)
- Build: NOT VERIFIED. `mvn compile` fails in the Claude session sandbox: Maven Central (repo.maven.apache.org) returns 403 from the egress proxy. Not a code defect.
- Tests: none exist in the repo.
- Docker: daemon unavailable in the sandbox (blocks Testcontainers / compose verification there).
- Push to GitHub: refused from the sandbox (Claude GitHub App not installed for the repo).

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

## Plan
**Phase 1 (next)** in units:
- 1.1 ledger-service: Flyway; accounts + balance projection; journal header + lines (DECIMAL(19,4)); single atomic balanced `POST /ledger/transfers` with ordered pessimistic locks and insufficient-funds check; unique reference for duplicate-posting prevention; immutable entities; reversal journal referencing original. Keep legacy endpoints temporarily, mark deprecated.
- 1.2 payment-service + user-service: BigDecimal end to end, `@Valid` DTOs, use ledger transfer API, remove 0.0 fallbacks.
- 1.3 Idempotency-Key + request fingerprint + unique constraint + concurrent-duplicate handling.
- 1.4 Tests: unit + concurrent overspend + balanced-journal invariant (Testcontainers MySQL; needs Docker).
**Phase 2** persistent saga (full state set, step history, recovery worker, unknown-outcome handling). Then Phases 3-9 per project instructions.

## Blockers / needs from owner
1. Build/test environment: either allow `repo.maven.apache.org` in the session network policy, or run this work locally (Claude Code on your machine) where Maven + Docker work.
2. Push: install the Claude GitHub App on `OmMishra22/securepay-core` or reconnect GitHub in Claude settings. Until then changes stay local in the session.

## Next recommended task
Phase 1.1 (ledger-service double-entry core), once a working `mvn` + Docker environment exists.
