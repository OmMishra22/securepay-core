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

## Open decision
Spring Boot upgrade target (3.3.x/3.4.x on Java 17) to be fixed at the start of Phase 1.1, once Maven resolution is available to verify it.
