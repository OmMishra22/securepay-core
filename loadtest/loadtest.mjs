// Load test with financial invariants. Zero dependencies (Node >= 20). Talks to the stack through the gateway.
//
//   cd loadtest
//   E2E_ADMIN_PASSWORD=<current admin password> node loadtest.mjs
//
// Phase 1 "spread": payments between many customers at a steady rate (what normal traffic looks like).
// Phase 2 "hot":    parallel payments from ONE account (the worst case: they queue on its ledger lock).
// After both phases it checks that money is conserved, no balance is negative and both reconciliations pass.
//
// Settings (environment):  LOAD_CUSTOMERS=8  LOAD_FUND=1000  LOAD_RATE=10 (payments/s)  LOAD_DURATION=30 (s)
//   LOAD_MAX_INFLIGHT=20  LOAD_HOT_PARALLEL=8  LOAD_HOT_ROUNDS=3  LOAD_MAX_P95_MS (fail above)  LOAD_MIN_OK_RATE (0..1)
//   E2E_BASE_URL=http://localhost:3000  E2E_ADMIN_USERNAME=admin  E2E_ADMIN_PASSWORD (required)
// Note: the gateway allows about 20 requests/s per client address (burst 40). Anything above that is counted as
// "throttled" and is the gateway protecting the services, not a failure of the services.
import { randomBytes } from 'node:crypto';
import { mkdirSync, writeFileSync } from 'node:fs';

const env = (k, d) => process.env[k] ?? d;
const BASE = env('E2E_BASE_URL', 'http://localhost:3000').replace(/\/$/, '');
const ADMIN_USER = env('E2E_ADMIN_USERNAME', 'admin');
const ADMIN_PASSWORD = env('E2E_ADMIN_PASSWORD', '');
const N = Number(env('LOAD_CUSTOMERS', 8));
const FUND = Number(env('LOAD_FUND', 1000));
const RATE = Number(env('LOAD_RATE', 10));
const DURATION = Number(env('LOAD_DURATION', 30));
const MAX_INFLIGHT = Number(env('LOAD_MAX_INFLIGHT', 20));
const HOT_PARALLEL = Number(env('LOAD_HOT_PARALLEL', 8));
const HOT_ROUNDS = Number(env('LOAD_HOT_ROUNDS', 3));
const MAX_P95 = env('LOAD_MAX_P95_MS', '') === '' ? null : Number(env('LOAD_MAX_P95_MS', ''));
const MIN_OK = env('LOAD_MIN_OK_RATE', '') === '' ? null : Number(env('LOAD_MIN_OK_RATE', ''));

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const rand = (n = 8) => randomBytes(n).toString('hex').slice(0, n);
const cents = (v) => Math.round(Number(v) * 100);
const fmt = (c) => (c / 100).toFixed(2);
const failures = [];
const check = (ok, msg) => { console.log(`${ok ? 'PASS' : 'FAIL'}  ${msg}`); if (!ok) failures.push(msg); };

async function http(method, path, { token, body, headers = {} } = {}) {
  const h = { Accept: 'application/json', ...headers };
  if (token) h.Authorization = `Bearer ${token}`;
  if (body !== undefined) h['Content-Type'] = 'application/json';
  const res = await fetch(`${BASE}/api${path}`, { method, headers: h, body: body !== undefined ? JSON.stringify(body) : undefined });
  const text = await res.text();
  let json = null;
  try { json = text ? JSON.parse(text) : null; } catch { /* not JSON, e.g. a gateway error page */ }
  return { status: res.status, body: json, text };
}

async function login(username, password) {
  for (let i = 0; i < 15; i++) { // sign-in is rate limited to 10/min; wait instead of failing
    const r = await http('POST', '/auth/login', { body: { username, password } });
    if (r.status !== 429) return r;
    await sleep(7000);
  }
  throw new Error('sign-in stayed rate limited');
}

async function signIn(username, password, nextPassword) {
  let r = await login(username, password);
  if (r.status !== 200) throw new Error(`login ${username}: ${r.status} ${r.text}`);
  if (r.body.mustChangePassword) {
    const next = nextPassword ?? `Tt1!${rand(16)}`;
    const c = await http('POST', '/auth/change-password', { token: r.body.accessToken, body: { currentPassword: password, newPassword: next } });
    if (c.status >= 300) throw new Error(`change password ${username}: ${c.status} ${c.text}`);
    r = await login(username, next);
  }
  return r.body.accessToken;
}

const percentile = (sorted, p) => (sorted.length ? sorted[Math.min(sorted.length - 1, Math.ceil((p / 100) * sorted.length) - 1)] : 0);

function newStats() { return { sent: 0, ok: 0, refused: {}, unknown: 0, throttled: 0, netErrors: 0, latencies: [], started: Date.now() }; }

/** One payment. A dropped connection is an unknown outcome, so it is retried with the SAME idempotency key. */
async function pay(stats, from, to, amount) {
  const key = `load-${rand(14)}`;
  const t0 = performance.now();
  stats.sent++;
  let r = null;
  for (let attempt = 0; attempt < 3 && !r; attempt++) {
    try {
      r = await http('POST', `/users/${from.cid}/payments`, { token: from.token, headers: { 'Idempotency-Key': key }, body: { toUserId: to.cid, amount } });
    } catch { stats.netErrors++; await sleep(300); }
  }
  stats.latencies.push(performance.now() - t0);
  if (!r) { stats.unknown++; return; }
  if (r.status === 429 || (r.status === 503 && r.body === null)) { stats.throttled++; return; }
  if (r.status < 300 && r.body?.status === 'COMPLETED') { stats.ok++; return; }
  if (r.status < 300) { stats.unknown++; return; }
  if (r.status === 503) { stats.unknown++; return; } // "may still complete": outcome unknown, never assumed failed
  const code = r.body?.errorCode ?? r.body?.failureCode ?? `HTTP_${r.status}`;
  stats.refused[code] = (stats.refused[code] ?? 0) + 1;
}

function report(title, s) {
  const lat = [...s.latencies].sort((a, b) => a - b);
  const secs = (Date.now() - s.started) / 1000;
  const refusedTotal = Object.values(s.refused).reduce((a, b) => a + b, 0);
  const out = {
    phase: title, seconds: Number(secs.toFixed(1)), sent: s.sent, completed: s.ok, refused: s.refused, unknownOutcome: s.unknown,
    throttledByGateway: s.throttled, droppedConnectionsRetried: s.netErrors,
    throughputPerSec: Number((s.ok / secs).toFixed(2)),
    latencyMs: { p50: Math.round(percentile(lat, 50)), p95: Math.round(percentile(lat, 95)), p99: Math.round(percentile(lat, 99)), max: Math.round(lat.at(-1) ?? 0) },
  };
  console.log(`\n== ${title}\n${JSON.stringify(out, null, 2)}`);
  return { ...out, refusedTotal };
}

async function balances(customers) {
  return Promise.all(customers.map(async (c) => cents((await http('GET', `/users/${c.cid}/balance`, { token: c.token })).body?.balance)));
}

async function main() {
  if (!ADMIN_PASSWORD) throw new Error('Set E2E_ADMIN_PASSWORD (the administrator\'s current password).');
  console.log(`Target ${BASE}: ${N} customers x ${FUND}, spread ${RATE}/s for ${DURATION}s, hot ${HOT_PARALLEL} parallel x ${HOT_ROUNDS} rounds`);

  console.log('Setting up users (sign-in is rate limited, this takes a minute)...');
  // The bootstrap password is temporary: the first test tool to run replaces it with a known follow-up
  // (the original plus a suffix), which is also what the end-to-end suite uses.
  const FOLLOW_UP = `${ADMIN_PASSWORD}Zz9!`;
  let adminToken;
  try { adminToken = await signIn(ADMIN_USER, ADMIN_PASSWORD, FOLLOW_UP); } catch { adminToken = await signIn(ADMIN_USER, FOLLOW_UP); }
  const staff = async (label, roles) => {
    const username = `load_${label}_${rand(6)}`; const temp = `Tt1!${rand(16)}`;
    const r = await http('POST', '/admin/users', { token: adminToken, body: { username, email: `${username}@example.test`, fullName: `Load ${label}`, temporaryPassword: temp, roles } });
    if (r.status >= 300) throw new Error(`create ${label}: ${r.status} ${r.text}`);
    return signIn(username, temp);
  };
  const operator = await staff('operator', ['OPERATOR']);
  const approver = await staff('approver', ['FINANCE_APPROVER']);

  const customers = [];
  for (let i = 0; i < N; i++) {
    const username = `load_c${i}_${rand(6)}`; const password = `Tt1!${rand(16)}`;
    let r;
    for (let attempt = 1; attempt <= 3; attempt++) { // the API itself says "please retry" on a 503; a username clash on retry would be a 409
      r = await http('POST', '/auth/register', { body: { username, fullName: `Load ${i}`, email: `${username}@example.test`, phone: `9${Math.floor(Math.random() * 1e9).toString().padStart(9, '0')}`, password } });
      if (r.status !== 503) break;
      console.log(`register attempt ${attempt} got 503 (${r.body?.errorCode ?? 'no code'}); retrying`);
      await sleep(3000);
    }
    if (r.status >= 300) throw new Error(`register: ${r.status} ${r.text}`);
    customers.push({ username, cid: r.body.customerId, token: await signIn(username, password) });
  }
  for (const c of customers) { // funding goes through maker-checker like everything else
    const m = await http('POST', '/users/funding-requests', { token: operator, body: { customerId: c.cid, amount: FUND, reason: 'load test funding' } });
    if (m.status >= 300) throw new Error(`funding request: ${m.status} ${m.text}`);
    const a = await http('POST', `/users/funding-requests/${m.body.id}/approve`, { token: approver, body: { note: 'load test' } });
    if (a.status >= 300) throw new Error(`funding approve: ${a.status} ${a.text}`);
    if (a.body?.status === 'APPROVED') await http('POST', `/users/funding-requests/${m.body.id}/complete`, { token: approver });
  }
  const totalFunded = cents(FUND) * N;
  for (let i = 0; i < 40; i++) { const b = await balances(customers); if (b.every((x) => x === cents(FUND))) break; await sleep(1000); }
  console.log('Setup done.');

  // Phase 1: steady rate between random pairs, bounded number in flight.
  const spread = newStats();
  const inflight = new Set();
  const end = Date.now() + DURATION * 1000;
  let next = Date.now();
  while (Date.now() < end) {
    if (inflight.size < MAX_INFLIGHT) {
      const a = customers[Math.floor(Math.random() * N)];
      let b = a; while (b === a) b = customers[Math.floor(Math.random() * N)];
      const p = pay(spread, a, b, (1 + Math.floor(Math.random() * 1000)) / 100).finally(() => inflight.delete(p));
      inflight.add(p);
    }
    next += 1000 / RATE;
    await sleep(Math.max(0, next - Date.now()));
  }
  await Promise.all(inflight);
  const spreadReport = report('spread (steady traffic)', spread);

  // Phase 2: one hot account, many parallel payments.
  const hot = newStats();
  const payer = customers[0];
  for (let round = 0; round < HOT_ROUNDS; round++) {
    await Promise.all(Array.from({ length: HOT_PARALLEL }, (_, i) => pay(hot, payer, customers[1 + (i % (N - 1))], 5)));
  }
  const hotReport = report(`hot account (${HOT_PARALLEL} parallel, ${HOT_ROUNDS} rounds)`, hot);

  // Invariants.
  console.log('\n== invariants');
  let last = null; let stable = 0; let b = await balances(customers);
  for (let i = 0; i < 60 && stable < 3; i++) { await sleep(1000); const now = await balances(customers); stable = JSON.stringify(now) === JSON.stringify(b) ? stable + 1 : 0; b = now; last = now; }
  const total = b.reduce((x, y) => x + y, 0);
  check(total === totalFunded, `money conserved: ${fmt(total)} == funded ${fmt(totalFunded)}`);
  check(b.every((x) => x >= 0), `no negative balance (lowest ${fmt(Math.min(...b))})`);
  for (const [name, path] of [['ledger', '/ledger/reconciliation/runs'], ['payments vs ledger', '/payments/reconciliation/runs']]) {
    const r = await http('POST', path, { token: operator });
    check(r.status < 300 && r.body?.status === 'OK', `${name} reconciliation OK${r.body?.status && r.body.status !== 'OK' ? ' ' + JSON.stringify(r.body.findings) : ''}`);
  }
  check(spreadReport.completed + hotReport.completed > 0, 'at least one payment completed');
  if (MAX_P95 !== null) check(spreadReport.latencyMs.p95 <= MAX_P95, `spread p95 ${spreadReport.latencyMs.p95} ms <= ${MAX_P95} ms`);
  if (MIN_OK !== null) {
    const rate = spreadReport.completed / Math.max(1, spreadReport.sent);
    check(rate >= MIN_OK, `spread completion rate ${(rate * 100).toFixed(1)}% >= ${(MIN_OK * 100).toFixed(0)}%`);
  }

  mkdirSync(new URL('./results/', import.meta.url), { recursive: true });
  const file = new URL(`./results/${new Date().toISOString().replace(/[:.]/g, '-')}.json`, import.meta.url);
  writeFileSync(file, JSON.stringify({ at: new Date().toISOString(), base: BASE, settings: { N, FUND, RATE, DURATION, HOT_PARALLEL, HOT_ROUNDS }, spread: spreadReport, hot: hotReport, finalBalances: last?.map(fmt), failures }, null, 2));
  console.log(`\nResults saved to ${file.pathname}`);
  if (failures.length) { console.error(`\n${failures.length} check(s) failed.`); process.exit(1); }
  console.log('\nAll checks passed.');
}

main().catch((e) => { console.error(e); process.exit(1); });
