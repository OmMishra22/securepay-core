# SecurePay Core

A digital banking and payments platform built as Spring Boot microservices, with a React web app, designed around
financial correctness: a double-entry ledger, idempotent payments, saga orchestration with compensation, maker-checker
approvals, role-based access control and full auditability.

It is a portfolio and learning project. It does **not** connect to any real payment network and has not been certified
or assessed against PCI DSS or any banking standard.

## What it does

| Area | What is implemented |
|---|---|
| Authentication | Sign-in with RS256-signed JWT access tokens and single-use rotating refresh tokens kept in an `HttpOnly` `SameSite=Strict` cookie (scripts cannot read them), lockout after failed attempts, forced password change for temporary passwords |
| Authorization | Role-based permissions enforced on the backend for every endpoint; customers can only reach their own account |
| Administration | Create, deactivate and unlock users, assign roles, reset passwords, browse the audit trail |
| Customer banking | Balance, send money (payee check, review, confirmation), statement, payment status |
| Payments | Saga orchestration, idempotency keys, compensating reversals, an explicit "unknown outcome" state instead of guessing on timeouts, clear refusal reasons shown to the customer |
| Ledger | Double-entry journals, immutable entries (database triggers), no deletes, reversals as new entries |
| Funding | Accounts are credited only through a reviewed funding request. Staff or the customer (for their own account) can request; a different staff approver decides |
| Configuration | Parameters (limits, switches) kept in a database with history; changes go through maker-checker |
| Events | Transactional outbox publishing to Kafka |
| Reconciliation | Ledger integrity checks and payments-versus-ledger checks, with findings |
| Operations | Docker one-click start, health checks, Prometheus metrics, Grafana dashboard, CI |

## Architecture

```mermaid
flowchart LR
  B[Browser] --> G[nginx gateway :3000<br/>React app + /api routes]
  G --> A[auth-service<br/>users, roles, JWT, audit]
  G --> U[user-service<br/>customers, funding, balance]
  G --> P[payment-service<br/>saga, approvals, recon]
  G --> C[config-service<br/>parameters, maker-checker]
  G --> N[notification-service]
  U --> P
  P --> L[ledger-service<br/>double-entry journals]
  P -. config .-> C
  P --> K[(Kafka)]
  K --> N
  A & U & P & C & L & N --> M[(MySQL<br/>one database + user per service)]
  PR[Prometheus] -. scrapes :8081 .-> A & U & P & C & L & N
  GF[Grafana :3001] --> PR
```

Only the gateway (port 3000) and Grafana (loopback only, port 3001) are reachable from the host. Services talk over an
internal Docker network, each with its own database and its own least-privilege MySQL user. Health and metrics live on
a private management port (8081) that the gateway never routes.

Key decisions and their trade-offs are recorded in [ARCHITECTURE_DECISIONS.md](ARCHITECTURE_DECISIONS.md).

## Run it

Requirements: Docker Desktop (or Docker Engine with Compose v2). Nothing else; Java and Node are not needed to run.

**Windows (PowerShell or Command Prompt)**
```
build-and-run.bat
```
**Linux / macOS**
```
./build-and-run.sh
```

The first run builds every image (several minutes), generates all secrets into a git-ignored `.env`, waits until every
service is healthy, and prints the URLs:

- Web app: http://localhost:3000
- Grafana: http://localhost:3001 (user `admin`, password `GRAFANA_ADMIN_PASSWORD` in `.env`)

The first administrator is created from `AUTH_BOOTSTRAP_ADMIN_*` in `.env` (random password) and must change it at first
sign-in. There are no default credentials in the repository.

| Script | Purpose |
|---|---|
| `build-and-run` | Build, start, wait for health, print URLs |
| `stop-all` | Stop containers, **keep all data** |
| `rebuild` | Rebuild images and restart |
| `reset-environment` | Delete **all** data and volumes (asks you to type RESET) |

**Optional HTTPS:** `build-and-run.bat -Https` (or `./build-and-run.sh --https`) serves the gateway at https://localhost:3443 with a self-signed
certificate (your browser warns once), redirects port 3000 to it, adds HSTS and marks the refresh cookie `Secure`. The mode is remembered until you
pass `-Http` / `--http`. For a real domain, mount your own certificate (see `docker-compose.https.yml`).

### Try the flows

1. Sign in as the administrator and change the password.
2. **Users**: create an `OPERATOR` and a `FINANCE_APPROVER` (temporary passwords; they must change them at first sign-in).
3. Register two customers from the sign-in page.
4. As the operator, **Operations → Funding**: request a credit for a customer. As the finance approver, approve it.
5. As the customer, send money to the other customer; open **Activity** for the statement and status.
6. As the operator, run both reconciliations; as the administrator, open **Audit**.

| Role | Can do |
|---|---|
| CUSTOMER | Own balance, payments, statement |
| ADMIN | Users, roles, audit; reads configuration, proposes parameter changes |
| OPERATOR | Payment investigation, reversal requests, funding requests, reconciliation runs |
| CUSTOMER | Own accounts and payments, and can request money for their own account (**Add money**) |
| FINANCE_APPROVER | Approves funding, reversals and configuration changes requested by others |
| AUDITOR | Read-only: audit trail, any account's ledger, reconciliation results |

## Tests and quality

| What | How |
|---|---|
| Service unit and integration tests (Testcontainers) | `mvn clean verify` inside a service folder |
| Frontend | `cd frontend && npm ci && npm test && npm run build` |
| End-to-end through the gateway | `cd e2e && npm test` (needs a running stack and `E2E_ADMIN_PASSWORD`; see the header of `e2e/securepay.e2e.test.mjs`) |
| Load and invariants | `cd loadtest && npm start` (see `loadtest/README.md`): steady and hot-account traffic, latency percentiles, money conservation, reconciliation |
| CI | GitHub Actions builds and tests every service, the frontend, validates compose, builds all images and runs the end-to-end suite on the full stack |

The end-to-end suite covers access control, maker-checker funding, idempotent replay, refusals, parallel payments that
must never overspend, conservation of money, reconciliation and audit.

## Sign in with Google (optional)

Off until you set `GOOGLE_CLIENT_ID` in `.env`, then `rebuild`. Customers can then use **Continue with Google** on the sign-in and register pages.

1. In Google Cloud Console create an **OAuth client ID** of type *Web application*.
2. Under *Authorised JavaScript origins* add `http://localhost:3000` (and your real address later). No redirect URI is needed.
3. Put the client id in `.env` as `GOOGLE_CLIENT_ID=...` (it is public, not a secret).

How it behaves: the backend verifies Google's token itself (signature, expiry, issuer, **this app's client id**, and that Google has verified the email). A first-time user is asked only for a phone number; the name and email come from Google and the email counts as confirmed. Returning users are found by Google's account id, never by email. If a password account with the same email already exists, Google sign-in is refused with a clear message rather than merged, because that password account may have been created by someone who never proved they own the address. A Google-created account has no password; use the admin password reset if one is ever needed.

## Email: confirmation and notifications

- **Confirmed addresses only.** After sign-up a link is mailed to the address. Until its owner opens it, the address is unconfirmed and **no account mail is sent to it**, so signing up with someone else's address cannot send them another customer's payment or funding emails. Links are single-use, expire after 24 hours, are stored only as a hash, and can be re-sent from the banner in the app (once a minute). The in-app inbox is unaffected: it is tied to the account.
- **Locally**, all mail goes to the Mailpit catcher at http://localhost:8025 and is delivered nowhere.
- **Sending real email.** Set these in `.env`, then run `rebuild`:
  ```
  NOTIFICATION_EMAIL_ENABLED=true
  NOTIFICATION_EMAIL_FROM=noreply@your-domain.example   # an address your provider lets you send from
  NOTIFICATION_APP_URL=https://your-bank.example        # the address people use; it is put in the links
  SMTP_HOST=smtp.your-provider.example
  SMTP_PORT=587
  SMTP_AUTH=true
  SMTP_STARTTLS=true
  SPRING_MAIL_USERNAME=your-smtp-user
  SPRING_MAIL_PASSWORD=your-smtp-password
  ```
  Use a transactional provider (SES, SendGrid, Brevo, Mailgun, or Gmail with an app password for a small demo) and set up SPF/DKIM for your sending domain, or the mail will land in spam. Real addresses only receive mail after they confirm. `NOTIFICATION_EMAIL_ENABLED=false` turns email off completely; people then cannot confirm addresses, so no account mail is sent.

## Repository layout

```
auth-service/          identity, JWT, roles, audit
user-service/          customers, balance, funding requests, payment entry point
payment-service/       saga engine, reversal approvals, payment reconciliation
ledger-service/        double-entry ledger, statement, ledger reconciliation
config-service/        parameter store with maker-checker
notification-service/  event consumer
frontend/              React 18 + TypeScript + Vite app and the nginx gateway
mysql/                 database and user bootstrap
monitoring/            Prometheus and Grafana provisioning
e2e/                   end-to-end tests
loadtest/              load test with financial invariants
scripts/               launcher used by the .bat/.sh wrappers
```

## Security notes

- The refresh token is never exposed to page scripts (`HttpOnly` cookie, custom-header check on refresh and logout). Set `AUTH_COOKIE_SECURE=true` behind HTTPS.
- Passwords are bcrypt hashed; JWTs are signed with RS256 and short-lived (10 minutes); refresh tokens are single use.
- Every protected endpoint checks a permission on the server; customer endpoints also check ownership.
- Sensitive actions are audited; funding, reversals and configuration changes require a second person.
- Secrets are generated locally into `.env` and never committed; services use per-service database users.
- Local use is plain HTTP by default; HTTPS mode is available (self-signed locally). Any real deployment must use a real certificate.

## Known limitations

- Kafka runs without authentication or encryption (development setup).
- Access tokens stay valid until they expire (10 minutes) after a user is deactivated.
- `user-service` still creates its schema with Hibernate `ddl-auto: update` rather than Flyway migrations.
- Reconciliation endpoints have no per-account owner check (staff only).
- Load tested only on a developer laptop through the gateway's rate limit; no real payment network, KYC or regulatory integration.

## Security review

[SECURITY_REVIEW.md](SECURITY_REVIEW.md) lists what was checked, what was fixed, and what remains open.

## Project history

[PROJECT_PROGRESS.md](PROJECT_PROGRESS.md) lists every completed unit, what was verified and how.
