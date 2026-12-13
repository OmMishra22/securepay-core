# Load test

Drives a running stack through the gateway and verifies financial invariants afterwards. No dependencies; Node 20+.

```powershell
cd loadtest
$env:E2E_ADMIN_PASSWORD = '<current administrator password>'
npm start
```

Linux/macOS: `E2E_ADMIN_PASSWORD=... node loadtest.mjs`

What it does
1. Creates its own users (`load_*`): an operator, a finance approver and N customers, and funds each customer through the normal maker-checker flow. Setup takes about a minute because sign-in is rate limited.
2. **Spread**: steady payments between random customers (default 10/s for 30 s).
3. **Hot account**: several parallel payments from one account, repeated; the worst case, because they queue on that account's ledger lock.
4. Checks that total money is unchanged, no balance is negative, and both reconciliations pass. Exit code 1 if any check fails.
5. Prints throughput and p50/p95/p99 latency, and saves a JSON file in `loadtest/results/` (git-ignored) so runs can be compared over time.

Outcomes are counted separately: completed, refused (with reason, e.g. `INSUFFICIENT_FUNDS`), unknown outcome (never treated as failure), throttled by the gateway, and dropped connections (retried with the same idempotency key, which cannot create a second payment).

| Setting | Default | Meaning |
|---|---|---|
| `LOAD_CUSTOMERS` | 8 | customers created and funded |
| `LOAD_FUND` | 1000 | funding per customer |
| `LOAD_RATE` | 10 | spread payments per second |
| `LOAD_DURATION` | 30 | spread phase seconds |
| `LOAD_MAX_INFLIGHT` | 20 | cap on concurrent spread payments |
| `LOAD_HOT_PARALLEL`, `LOAD_HOT_ROUNDS` | 8, 3 | hot account parallelism and rounds |
| `LOAD_MAX_P95_MS`, `LOAD_MIN_OK_RATE` | unset | optional pass/fail thresholds |
| `E2E_BASE_URL`, `E2E_ADMIN_USERNAME`, `E2E_ADMIN_PASSWORD` | localhost:3000, admin, required | target and administrator |

Administrator password: on a fresh stack the bootstrap password is temporary. The first of the e2e suite or this tool to run changes it to the original plus `Zz9!`; both tools try the original first and then that value. On a stack whose administrator already chose a password, give that password.

Limits to know about
- The gateway allows about 20 requests per second (burst 40) per client address, so a single machine cannot push the services harder than that through it. Rates above it show up as "throttled", which is the limiter working. To measure raw service capacity, raise the `api` limit in `frontend/nginx.conf` temporarily.
- Access tokens last 10 minutes; keep runs under about 8 minutes.
- Numbers from Docker Desktop on a laptop are for comparing before and after a change on the same machine, not absolute capacity claims.

## Where did the time go?

Right after a run, `node latency-report.mjs 15m` prints each endpoint's call count, mean latency and share of the total time spent serving requests, using the services' own metrics from Prometheus (queried inside Docker; nothing extra is published). A call that is cheap by nature but shows a large mean, such as a simple account lookup, points at overhead in the request path rather than in the business logic.
