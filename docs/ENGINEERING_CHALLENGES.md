# Engineering challenges and how they were solved

Interview notebook for SecurePay Core. Each entry: **Problem → Root cause → Fix → What to say**. Numbers are from our own measurements and CI runs. Nothing here claims PCI DSS or bank-grade certification; the money is simulated.

A good opening line: *"The project was AI-assisted and human-directed: I set the requirements, reviewed the design decisions, ran it locally and verified every change through CI and my own testing."* Be upfront about this; every item below is something you can explain because you saw it fail and watched it get fixed.

---

## A. Problems we hit and solved

### 1. Slow service-to-service calls caused by password hashing
- **Problem:** Under load, ledger calls took 240 ms and throughput on a single hot account was 7 requests per second.
- **Root cause:** Services called each other with HTTP Basic credentials, checked with BCrypt. BCrypt is deliberately slow, which is right for human passwords and wrong for a high-entropy machine secret checked on every request.
- **Fix:** `MachineSecretEncoder`: SHA-256 plus a constant-time comparison, only for machine credentials.
- **Result:** ledger calls 240 ms → 15–19 ms; spread p50 3183 ms → 576 ms; hot account 7.05/s → 28.6/s; all financial invariants still passed.
- **Say:** "I measured first, found the hash cost, and changed only the machine path. Human passwords still use BCrypt."
- **Honest footnote:** a tail remains (p95 about 5 s, rare 30 s) and its cause is not diagnosed yet.

### 2. Events lost between a database commit and Kafka
- **Problem:** Writing to the database and publishing to Kafka are two systems; a crash between them loses or duplicates an event.
- **Fix:** Transactional outbox in user-service, auth-service and payment side: the event row is written in the same transaction as the change, and a scheduled publisher relays it (acks=all, idempotent producer, ordered, stops at the first failure). Consumers are idempotent (`processed_events`) with dead-letter topics.
- **Bug found on the way:** `last_error` was truncated to 300 characters but the column was VARCHAR(255), so a long error would have broken the publisher. Fixed to 250.
- **Say:** "At-least-once delivery plus idempotent consumers gives effectively-once effects."

### 3. A consumer silently missed messages: the partition race
- **Problem:** CI failed intermittently: a "money request received" email never arrived.
- **Root cause:** notification-service auto-created `account.events` with 1 partition before user-service raised it to 3. Consumers only notice new partitions at the next metadata refresh, 5 minutes by default.
- **Fix:** the consumer declares the topic with 3 partitions (kept equal to the producers' setting) and refreshes metadata every 30 s.
- **Say:** "Topic ownership matters. Later we also disabled auto-creation entirely (see 9)."

### 4. Anyone could register with someone else's email
- **Problem:** A user could sign up with another person's address, and that person would receive their credit and debit emails.
- **Fix:** Email verification: 256-bit random token, only its SHA-256 hash stored, single use through a conditional UPDATE, 24 h expiry, resend throttled. Notification-service asks auth-service for the address and only gets one if it is verified; unverified addresses are skipped, never mailed. Emails contain no balances or account numbers, and addresses are never logged.
- **Say:** "Treat contact details as unverified until proven; make the safe behaviour the default."

### 5. Emails must never block or lose events
- **Design:** The Kafka handler only records an inbox row and queues the email. A separate scheduled `EmailDispatcher` sends with exponential backoff, 8 attempts, at-least-once. A mail outage cannot stall event processing.

### 6. A deactivated user's token still worked for up to 10 minutes
- **Problem:** JWTs are stateless; deactivating an account did not stop an already-issued access token.
- **Fix:** The nginx gateway calls auth-service `GET /auth/session-check` (token valid and account ACTIVE) through `auth_request` on every protected route, caching successes for 5 seconds. Window: 10 min → about 5 s. If auth-service is down, the gateway fails closed.
- **Two real nginx gotchas found by the e2e test:**
  1. Regex captures (`$1`) are lost after the `auth_request` subrequest, so proxied paths came out empty. Fix: copy to a variable first.
  2. Variables are shared with the subrequest: the check location reused `$up`, which re-pointed real requests to auth-service and produced 404s. Fix: a distinct variable name.
- **Say:** "Stateless tokens trade revocation speed for scalability; I bought most of it back with a short-lived cache at the edge, and chose fail-closed on purpose."

### 7. Schema owned by Hibernate
- **Problem:** user-service used `ddl-auto: update`, so the schema was not reviewed or versioned.
- **Fix:** Flyway with a `V1__baseline.sql` mirroring the existing tables. `baseline-on-migrate` adopts existing databases as version 1 (so no data is touched); a fresh database runs V1; Hibernate now only validates.
- **Say:** "The tricky part was the existing databases: baseline, don't recreate."

### 8. Kafka was open to anything on the network
- **Fix:** SASL/PLAIN with one credential per service, a StandardAuthorizer, and a one-shot `kafka-init` job that applies least-privilege ACLs (publishers write only their own topic; notification only reads). Services wait for that job. Secrets are generated into `.env`, never committed.
- **Known gap:** SASL_PLAINTEXT is not encrypted. A real deployment needs SASL_SSL.

### 9. ACLs broke the consumer: `TOPIC_AUTHORIZATION_FAILED`
- **Root cause:** A consumer asking for a topic that does not exist yet triggers broker auto-creation, which needs the Create permission, which the consumer deliberately did not have.
- **Fix:** Disable auto-creation on the broker and on the consumer; the owning service declares its topics.
- **Say:** "Tightening security exposed a hidden implicit behaviour. CI caught it."

### 10. Real email failed only for transaction mail
- **Problem:** Verification mail arrived through Brevo, but payment notifications stayed PENDING.
- **Diagnosis:** The log only said `MailSendException`. We added the provider's reason to the log with email addresses stripped. That showed `UnknownHostException`.
- **Root cause:** notification-service was only on the Docker `internal: true` network, which has no route out. Auth-service was on both networks, which is why it worked.
- **Fix:** attach notification-service to the `public` network (no ports published) and note the egress trade-off.
- **Say:** "Observability first: make the error visible without leaking PII, then fix."

### 11. Customers adding money safely (maker-checker)
- **Rules:** A customer files a request for their own account (customer id taken from the token, never from the body). A different staff member with `FUNDING_APPROVE` decides. The ledger credit posts exactly once. Limits: maximum amount and a maximum number of pending requests.
- **Trade-off we accepted and documented:** the pending cap is soft (count, then insert, no lock), so a race could exceed it by one; the money invariants do not depend on it.

### 12. Flaky tests, and what they taught us
- Mockito `UnfinishedStubbing` from nesting a mock call inside `when(...)`. Fixed by capturing first.
- A frontend test clicked a button that is disabled until the list loads. It passed locally and failed on slow CI. We replaced timeouts with waiting for the real condition.
- **Say:** "A flaky test is a bug report. Raising the timeout only hid it; the race was in the test."

### 13. Working without being able to compile Java
- The sandbox could not reach Maven Central, so every Java change was verified by GitHub CI (backend matrix, frontend, images, end-to-end, HTTPS gateway). The e2e suite grew from 19 to 21 tests.
- **Say:** "Small PRs, CI as the gate, and I never reported something as working before it was."

### 14. Sign in with Google without opening an account-takeover hole
- **Decision:** accounts are found by Google's stable subject id, never by email, and an existing password account with the same email is not merged automatically. Reason: that account may have been registered by an attacker who never proved they own the address; auto-linking would give them the victim's Google login ("pre-hijacking").
- **Verification:** the backend checks Google's signature, expiry, issuer, that the token was issued for our client id (stops a token meant for another app), and `email_verified`. The tests use a locally generated key in place of Google's, so the real logic runs without the network.
- **Say:** "Convenience features are identity features; I treated email as a claim, not an identifier."

---

## B. Known gaps and how we would approach them (be honest about these)

| Gap | Why it matters | Plan |
|---|---|---|
| Kafka traffic not encrypted | Readable by anything on the Docker network | SASL_SSL with certificates |
| 5 s p95 tail and dropped connections under burst | Unknown cause | Capture gateway 50x, upstream and connection-pool (Hikari) logs during a load test |
| Reconciliation has no per-account scope | Operators see all accounts | Scope by account where a customer-facing view is added (payment-side evidence is now append-only via DB triggers) |
| No real payment provider | All money is simulated; sandbox success is not production readiness | Provider abstraction, webhook ingestion, settlement reconciliation |
| No merchant tenancy | Cannot serve businesses | Tenant id on every table and token claim |
| Gateway fails closed if auth-service is down | Availability coupling | Replicas, health-based fallback policy |
| nginx master runs as root | Hardening | Unprivileged nginx image |
| Notification container can reach the internet | Egress | Firewall allow-list to the SMTP host |
| Major dependency upgrades deferred | Maintenance | Planned upgrade PRs with CI |
| Not PCI DSS or bank-grade | Honesty | Never claim it; legal and compliance advice needed for real money |

## C. Questions to practise

1. How do you guarantee a payment is not applied twice? (idempotency keys, one conditional posting, ledger reference uniqueness)
2. What happens if Kafka is down when a payment completes? (outbox keeps the row; publisher retries in order)
3. Why not 2PC? (Saga with compensations and reversals; each service owns its database)
4. How do you revoke a JWT? (short expiry, refresh rotation, gateway session check)
5. Why six services? Honest answer: it demonstrates boundaries; a modular monolith would be simpler for a solo product, and merging is possible if needed.
