# Security review (Phase 9)

Scope: this repository as of Phase 9.4. It is a self-review by the project, not an independent audit or certification.
SecurePay Core makes no PCI DSS or bank-grade claim.

## Checked and found sound
| Area | Evidence |
|---|---|
| Authorization on every endpoint | `@PreAuthorize` permissions plus ownership checks; `e2e` tests cover anonymous, cross-customer, self-credit and staff-limit cases |
| Maker-checker | Single conditional UPDATE; maker cannot approve own request; covered by `e2e` |
| Money safety | `BigDecimal`/DECIMAL, ledger triggers, idempotency, row-lock ordering; parallel-overspend test and both reconciliations in `e2e` |
| Passwords | bcrypt, lockout after repeated failures, gateway sign-in rate limit |
| Tokens | RS256 JWT, 10 minute access token in memory, single-use rotating refresh token with reuse detection |
| Injection | JPA/JPQL with bound parameters; the only concatenated SQL (ledger reconciliation) joins fixed constants, never user input |
| Secrets | Generated locally into a git-ignored `.env`; none in the repository; per-service least-privilege DB users |
| Logging | No request bodies, passwords or tokens are logged; error responses carry a generic message for unexpected failures; `show-sql` is off everywhere |
| Network exposure | Only the gateway (3000) and loopback-only Grafana (3001) are published; management port 8081 is internal |

## Fixed in this review
- Refresh token moved from `sessionStorage` to an `HttpOnly`, `SameSite=Strict` cookie with a custom-header check (ADR-027).
- `react-router` upgraded to 7.18.7: the 6.x line had open-redirect and ReDoS advisories with no 6.x fix. Production dependencies now audit clean; CI fails on high advisories (`npm audit --omit=dev`).
- Java services run as an unprivileged user with `no-new-privileges` and all Linux capabilities dropped.
- user-service no longer logs SQL (`show-sql` was on).
- nginx no longer advertises its version.
- Spring Boot 3.1.6 (out of support) upgraded to 3.5.16 in all six services (Phase 9.6).
- Optional HTTPS mode for the gateway (Phase 9.7), verified in CI.
- Dependabot opens weekly update PRs for Maven, npm and GitHub Actions.

## Open (accepted for now, in priority order)
1. **TLS is optional locally.** HTTPS mode exists (self-signed certificate, redirect, short-lived HSTS, `Secure` cookie) and CI tests it; the default is still plain HTTP on localhost. A real deployment needs a real certificate and a long HSTS lifetime.
2. ~~Access tokens outlive deactivation~~ **Reduced to about 5 seconds** (Phase 10.4): the gateway checks every protected request against auth-service `/auth/session-check` (token valid and account ACTIVE; successes cached 5 s). If auth-service is down the gateway fails closed (protected calls return 5xx). Services still validate the JWT themselves.
3. ~~Kafka is PLAINTEXT~~ **Authenticated and authorised** (Phase 10.6): SASL/PLAIN with one credential per service and ACLs applied by the `kafka-init` job (publishers write only their own topic; notification-service only reads). **Still open:** SASL_PLAINTEXT is not encrypted, so traffic on the private Docker network is readable by anything on it; use SASL_SSL (or SCRAM) with certificates in a real deployment. The broker port is not published to the host.
4. ~~user-service schema created by Hibernate `ddl-auto: update`~~ **Resolved** (Phase 10.5): Flyway `V1__baseline.sql`; existing databases are baselined at version 1; Hibernate runs with `ddl-auto: validate`.
5. **Reconciliation** endpoints are staff only but have no per-account scope. ~~Payment-side tables had no immutability triggers~~ Resolved (Phase 10.10): `saga_events` and the reconciliation run and finding tables now reject UPDATE and DELETE in the database.
6. **nginx** master process runs as root inside its container (workers are unprivileged); an unprivileged nginx image would need a different listen port.
7. Dev-only: `docker-compose.dev-db.yml` publishes MySQL on loopback; do not use it outside a development machine.
8. No dependency or container image vulnerability scan for Java/OS layers beyond Dependabot update PRs.

- notification-service is on the `public` network as well as `internal` so it can reach a real SMTP provider; it publishes no ports. Without it, real e-mail fails with UnknownHostException (the internal network has no route out). Restrict egress at the firewall in a real deployment.
