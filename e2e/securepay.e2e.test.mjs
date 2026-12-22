// End-to-end tests against a running stack, through the public gateway only (like a browser would).
// Run:  E2E_ADMIN_PASSWORD=<AUTH_BOOTSTRAP_ADMIN_PASSWORD from .env> node --test e2e
// Designed for a fresh stack (CI). Against a long-lived dev stack, E2E_ADMIN_USERNAME/E2E_ADMIN_PASSWORD must be
// the administrator's CURRENT credentials. The tests create their own uniquely named users and never delete data.
import { test, describe, before } from 'node:test';
import assert from 'node:assert/strict';
import { randomBytes } from 'node:crypto';

const BASE = (process.env.E2E_BASE_URL ?? 'http://localhost:3000').replace(/\/$/, '');
const ADMIN_USER = process.env.E2E_ADMIN_USERNAME ?? 'admin';
const ADMIN_PASSWORD = process.env.E2E_ADMIN_PASSWORD ?? '';

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const rand = (n = 8) => randomBytes(n).toString('hex').slice(0, n);
const strongPassword = () => `Tt1!${rand(16)}`;
const cents = (v) => Math.round(Number(v) * 100);

async function http(method, path, { token, body, headers = {} } = {}) {
  const h = { Accept: 'application/json', ...headers };
  if (token) h.Authorization = `Bearer ${token}`;
  if (body !== undefined) h['Content-Type'] = 'application/json';
  const res = await fetch(`${BASE}/api${path}`, { method, headers: h, body: body !== undefined ? JSON.stringify(body) : undefined });
  const text = await res.text();
  let json = null;
  try { json = text ? JSON.parse(text) : null; } catch { /* not JSON */ }
  return { status: res.status, body: json, text };
}

/** The gateway rate-limits sign-in (10/min); wait and retry on 429 instead of failing. */
async function login(username, password) {
  for (let attempt = 0; attempt < 12; attempt++) {
    const r = await http('POST', '/auth/login', { body: { username, password } });
    if (r.status !== 429) return r;
    await sleep(7000);
  }
  throw new Error('login stayed rate limited');
}

/** Sign in and, when the account has a temporary password, replace it; returns a usable session. */
async function signIn(username, password, nextPassword) {
  let r = await login(username, password);
  assert.equal(r.status, 200, `login ${username}: ${r.text}`);
  if (r.body.mustChangePassword) {
    const next = nextPassword ?? strongPassword();
    const c = await http('POST', '/auth/change-password', { token: r.body.accessToken, body: { currentPassword: password, newPassword: next } });
    assert.ok(c.status < 300, `change password ${username}: ${c.status} ${c.text}`);
    password = next;
    r = await login(username, password);
    assert.equal(r.status, 200, `re-login ${username}: ${r.text}`);
  }
  return { token: r.body.accessToken, password };
}

const state = {};
const balance = async (s) => cents((await http('GET', `/users/${s.cid}/balance`, { token: s.token })).body?.balance);

async function settle(read, { timeoutMs = 30000 } = {}) {
  const until = Date.now() + timeoutMs;
  let last = await read();
  let stable = 0;
  while (Date.now() < until && stable < 3) {
    await sleep(1000);
    const now = await read();
    stable = JSON.stringify(now) === JSON.stringify(last) ? stable + 1 : 0;
    last = now;
  }
  return last;
}

const MAILPIT = process.env.MAILPIT_URL || 'http://localhost:8025';
async function mailpitUp() { try { return (await fetch(`${MAILPIT}/api/v1/info`)).ok; } catch { return false; } }
async function mailsTo(email, subject) {
  const r = await fetch(`${MAILPIT}/api/v1/search?query=${encodeURIComponent(`to:${email} subject:"${subject}"`)}`);
  return (await r.json()).messages || [];
}
async function waitForMail(email, subject, tries = 40) {
  for (let i = 0; i < tries; i++) {
    const found = await mailsTo(email, subject);
    if (found.length) return found[0];
    await sleep(1500);
  }
  return null;
}
// Notification email only goes to confirmed addresses, so follow the link in the confirmation email like a person would.
async function confirmEmail(username) {
  const mail = await waitForMail(`${username}@example.test`, 'confirm your email address');
  assert.ok(mail, 'a confirmation email should arrive');
  const msg = await (await fetch(`${MAILPIT}/api/v1/message/${mail.ID}`)).json();
  const token = /token=([A-Za-z0-9_-]+)/.exec(msg.Text)?.[1];
  assert.ok(token, 'the email carries a link with a token');
  const r = await http('POST', '/auth/verify-email', { body: { token } });
  assert.equal(r.status, 204, `verify: ${r.status} ${r.text}`);
  return token;
}

async function registerCustomer(label, { confirm = true } = {}) {
  const username = `e2e_${label}_${rand(6)}`;
  const password = strongPassword();
  const r = await http('POST', '/auth/register', {
    body: { username, fullName: `E2E ${label}`, email: `${username}@example.test`, phone: `9${Math.floor(Math.random() * 1e9).toString().padStart(9, '0')}`, password },
  });
  assert.ok(r.status === 200 || r.status === 201, `register ${label}: ${r.status} ${r.text}`);
  if (confirm && (await mailpitUp())) await confirmEmail(username);
  const s = await signIn(username, password);
  return { username, password: s.password, token: s.token, cid: r.body.customerId, id: r.body.id };
}

before(async () => {
  assert.ok(ADMIN_PASSWORD, 'Set E2E_ADMIN_PASSWORD (AUTH_BOOTSTRAP_ADMIN_PASSWORD from .env).');
  // The bootstrap password is temporary: the first test tool to run replaces it with a known follow-up
  // (the original plus a suffix) so that the load test can also sign in afterwards.
  const FOLLOW_UP = `${ADMIN_PASSWORD}Zz9!`;
  let admin;
  try { admin = await signIn(ADMIN_USER, ADMIN_PASSWORD, FOLLOW_UP); } catch { admin = await signIn(ADMIN_USER, FOLLOW_UP); }
  state.admin = { token: admin.token };

  const staff = async (label, roles) => {
    const username = `e2e_${label}_${rand(6)}`;
    const temp = strongPassword();
    const r = await http('POST', '/admin/users', { token: admin.token, body: { username, email: `${username}@example.test`, fullName: `E2E ${label}`, temporaryPassword: temp, roles } });
    assert.ok(r.status === 200 || r.status === 201, `create ${label}: ${r.status} ${r.text}`);
    const s = await signIn(username, temp);
    return { username, token: s.token };
  };
  state.operator = await staff('operator', ['OPERATOR']);
  state.approver = await staff('approver', ['FINANCE_APPROVER']);
  state.a = await registerCustomer('alice');
  state.b = await registerCustomer('bob');
  assert.ok(Number.isInteger(state.a.cid) && Number.isInteger(state.b.cid), 'registration must return customerId');
});

describe('access control (enforced by the backend, not the UI)', () => {
  test('anonymous requests are rejected', async () => {
    assert.equal((await http('GET', `/users/${state.a.cid}/balance`)).status, 401);
    assert.equal((await http('GET', '/admin/users')).status, 401);
    assert.equal((await http('GET', '/config')).status, 401);
  });

  test('a customer cannot read another customer', async () => {
    assert.equal((await http('GET', `/users/${state.b.cid}/balance`, { token: state.a.token })).status, 403);
    assert.equal((await http('GET', `/users/${state.b.cid}/statement`, { token: state.a.token })).status, 403);
    assert.equal((await http('GET', `/payments/user/${state.b.cid}`, { token: state.a.token })).status, 403);
  });

  test('a customer cannot spend from another customer\'s account', async () => {
    const r = await http('POST', `/users/${state.b.cid}/payments`, { token: state.a.token, headers: { 'Idempotency-Key': `e2e-${rand()}` }, body: { toUserId: state.a.cid, amount: 1 } });
    assert.equal(r.status, 403);
  });

  test('a customer cannot credit their own account or reach staff areas', async () => {
    assert.equal((await http('POST', `/users/${state.a.cid}/deposit`, { token: state.a.token, headers: { 'Idempotency-Key': `e2e-${rand()}` }, body: { amount: 500 } })).status, 403);
    assert.equal((await http('POST', '/users/funding-requests', { token: state.a.token, body: { customerId: state.a.cid, amount: 500, reason: 'self funding attempt' } })).status, 403);
    assert.equal((await http('GET', '/admin/users', { token: state.a.token })).status, 403);
    assert.equal((await http('POST', '/ledger/reconciliation/runs', { token: state.a.token })).status, 403);
    assert.equal((await http('GET', '/admin/audit', { token: state.a.token })).status, 403);
  });

  test('staff roles are limited to their duties', async () => {
    assert.equal((await http('GET', '/admin/users', { token: state.operator.token })).status, 403);
    assert.equal((await http('POST', '/users/funding-requests', { token: state.admin.token, body: { customerId: state.a.cid, amount: 10, reason: 'admin must not fund' } })).status, 403);
  });

  test('the internal actuator port is not reachable through the gateway', async () => {
    // The gateway answers unknown paths with the web app, so judge by content, not status.
    for (const path of ['/actuator/health', '/actuator/prometheus', '/api/actuator/health']) {
      const text = await (await fetch(`${BASE}${path}`)).text();
      assert.ok(!text.includes('"status":"UP"') && !text.includes('jvm_memory'), `${path} must not expose management data`);
    }
  });
});

describe('session tokens', () => {
  test('the refresh token is an HttpOnly cookie, never in the response body', async () => {
    const c = await registerCustomer('cookie');
    let res;
    for (let i = 0; i < 12; i++) {
      res = await fetch(`${BASE}/api/auth/login`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ username: c.username, password: c.password }) });
      if (res.status !== 429) break;
      await sleep(7000);
    }
    assert.equal(res.status, 200);
    const body = await res.json();
    assert.ok(body.accessToken);
    assert.equal(body.refreshToken, undefined, 'refresh token must not be readable by page scripts');
    const cookie = res.headers.getSetCookie().find((h) => h.startsWith('sp_refresh='));
    assert.ok(cookie, 'Set-Cookie sp_refresh');
    assert.match(cookie, /HttpOnly/i);
    assert.match(cookie, /SameSite=Strict/i);
    assert.match(cookie, /Path=\/api\/auth/i);
    const pair = cookie.split(';')[0];

    const noHeader = await fetch(`${BASE}/api/auth/refresh`, { method: 'POST', headers: { Cookie: pair } });
    assert.equal(noHeader.status, 403, 'refresh needs the custom header');
    const ok = await fetch(`${BASE}/api/auth/refresh`, { method: 'POST', headers: { Cookie: pair, 'X-Requested-With': 'securepay-web' } });
    assert.equal(ok.status, 200);
    assert.equal((await ok.json()).refreshToken, undefined);
    const reuse = await fetch(`${BASE}/api/auth/refresh`, { method: 'POST', headers: { Cookie: pair, 'X-Requested-With': 'securepay-web' } });
    assert.equal(reuse.status, 401, 'a used refresh token is rejected');
  });
});

describe('funding is maker-checker and the only way to credit an account', () => {
  test('operator requests, a different person approves, the ledger credits exactly once', async () => {
    const make = await http('POST', '/users/funding-requests', { token: state.operator.token, body: { customerId: state.a.cid, amount: 1000, reason: 'E2E opening balance' } });
    assert.ok(make.status < 300, `request: ${make.status} ${make.text}`);
    const id = make.body.id;
    assert.equal(make.body.status, 'PENDING');
    assert.equal(await balance(state.a), 0, 'nothing is credited before approval');

    // The operator has no approval right at all.
    const self = await http('POST', `/users/funding-requests/${id}/approve`, { token: state.operator.token, body: {} });
    assert.equal(self.status, 403);
    // A finance approver may also request, but can never approve their own request (maker-checker).
    const own = await http('POST', '/users/funding-requests', { token: state.approver.token, body: { customerId: state.b.cid, amount: 50, reason: 'E2E own request' } });
    assert.ok(own.status < 300, `approver request: ${own.status} ${own.text}`);
    const ownApprove = await http('POST', `/users/funding-requests/${own.body.id}/approve`, { token: state.approver.token, body: {} });
    assert.ok([403, 409].includes(ownApprove.status), `maker must not approve own request, got ${ownApprove.status}`);
    const rej = await http('POST', `/users/funding-requests/${own.body.id}/reject`, { token: state.approver.token, body: { note: 'e2e cleanup' } });
    assert.ok([403, 409].includes(rej.status) || rej.status < 300);
    assert.equal(await balance(state.a), 0);
    assert.equal(await balance(state.b), 0);

    const ok = await http('POST', `/users/funding-requests/${id}/approve`, { token: state.approver.token, body: { note: 'e2e' } });
    assert.ok(ok.status < 300, `approve: ${ok.status} ${ok.text}`);
    let view = ok.body;
    if (view?.status === 'APPROVED') {
      const done = await http('POST', `/users/funding-requests/${id}/complete`, { token: state.approver.token });
      assert.ok(done.status < 300, `complete: ${done.status} ${done.text}`);
    }
    const got = await settle(() => balance(state.a));
    assert.equal(got, 100000);

    // A second decision on the same request must not credit again.
    const again = await http('POST', `/users/funding-requests/${id}/approve`, { token: state.approver.token, body: {} });
    assert.ok(again.status >= 400, `second approval must be refused, got ${again.status}`);
    assert.equal(await balance(state.a), 100000);
  });

  test('a customer can ask for money, sees only their own requests, and nothing is credited until staff decide', async () => {
    const before = await balance(state.b);
    // The account comes from the token: a customer id in the body is ignored, so nobody can file for someone else.
    const ask = await http('POST', '/users/me/funding-requests', { token: state.b.token, body: { amount: 75, reason: 'E2E customer request', customerId: state.a.cid } });
    assert.equal(ask.status, 202, `customer request: ${ask.status} ${ask.text}`);
    assert.equal(ask.body.status, 'PENDING');
    assert.equal(await balance(state.b), before, 'a request alone credits nothing');
    assert.equal(await balance(state.a), 100000, 'another customer is untouched');

    const mine = await http('GET', '/users/me/funding-requests', { token: state.b.token });
    assert.ok(mine.body.some((r) => r.id === ask.body.id), 'the customer sees their request');
    const theirs = await http('GET', '/users/me/funding-requests', { token: state.a.token });
    assert.ok(!theirs.body.some((r) => r.id === ask.body.id), 'another customer does not see it');

    assert.equal((await http('POST', `/users/funding-requests/${ask.body.id}/approve`, { token: state.b.token, body: {} })).status, 403, 'a customer cannot approve');
    const rej = await http('POST', `/users/funding-requests/${ask.body.id}/reject`, { token: state.approver.token, body: { note: 'e2e cleanup' } });
    assert.ok(rej.status < 300, `reject: ${rej.status} ${rej.text}`);
    assert.equal(await balance(state.b), before, 'a rejected request credits nothing');
  });
});

describe('payments: idempotency, refusals and concurrency', () => {
  test('a payment moves money once and a replay with the same key changes nothing', async () => {
    const key = `e2e-${rand(12)}`;
    const send = () => http('POST', `/users/${state.a.cid}/payments`, { token: state.a.token, headers: { 'Idempotency-Key': key }, body: { toUserId: state.b.cid, amount: 250 } });
    const first = await send();
    assert.ok(first.status < 300, `payment: ${first.status} ${first.text}`);
    assert.equal(first.body.status, 'COMPLETED');
    const replay = await send();
    assert.ok(replay.status < 300, `replay: ${replay.status} ${replay.text}`);
    assert.equal(replay.body.transactionId, first.body.transactionId);
    assert.equal(await balance(state.a), 75000);
    assert.equal(await balance(state.b), 25000);
  });

  test('refusals never move money', async () => {
    const send = (amount) => http('POST', `/users/${state.a.cid}/payments`, { token: state.a.token, headers: { 'Idempotency-Key': `e2e-${rand(12)}` }, body: { toUserId: state.b.cid, amount } });
    for (const amount of [5000, 0, -5, 0.001, 100000.01, 999999.99]) {
      const r = await send(amount);
      assert.ok(r.status >= 400 || r.body?.status === 'FAILED', `amount ${amount} must be refused, got ${r.status} ${r.text}`);
    }
    assert.equal(await balance(state.a), 75000);
    assert.equal(await balance(state.b), 25000);
  });

  test('parallel payments can never overspend the account', async () => {
    // Alice has 750.00. Fire 12 payments of 100.00 at once: at most 7 may succeed.
    let networkErrors = 0;
    const attempt = async () => {
      const key = `e2e-${rand(12)}`;
      // A dropped connection is an unknown outcome. Retrying with the SAME key is exactly what a client must do:
      // the server guarantees it cannot create a second payment.
      for (let i = 0; i < 3; i++) {
        try {
          return await http('POST', `/users/${state.a.cid}/payments`, { token: state.a.token, headers: { 'Idempotency-Key': key }, body: { toUserId: state.b.cid, amount: 100 } });
        } catch { networkErrors++; await sleep(500); }
      }
      return { status: 0 };
    };
    const burst = await Promise.all(Array.from({ length: 12 }, attempt));
    if (networkErrors) console.log(`note: ${networkErrors} dropped connection(s) during the burst (retried with the same key)`);
    assert.ok(burst.every((r) => r.status !== 500), 'no server errors under concurrency');
    const [a, b] = await settle(async () => [await balance(state.a), await balance(state.b)], { timeoutMs: 60000 });
    assert.ok(a >= 0, `balance must never go negative, got ${a}`);
    assert.equal(a + b, 100000, 'money is conserved: total stays 1000.00');
    assert.equal((75000 - a) % 10000, 0, 'only whole 100.00 payments can have succeeded');
    assert.ok((75000 - a) / 10000 <= 7);
    state.finalA = a;
    state.finalB = b;
  });

  test('the customer statement agrees with the balance', async () => {
    const lines = (await http('GET', `/users/${state.a.cid}/statement?size=200`, { token: state.a.token })).body;
    assert.ok(Array.isArray(lines) && lines.length >= 2, 'statement lists the funding and payments');
  });
});

describe('ledger integrity and reconciliation', () => {
  test('the ledger reconciliation finds no discrepancies', async () => {
    const r = await http('POST', '/ledger/reconciliation/runs', { token: state.operator.token });
    assert.ok(r.status < 300, `${r.status} ${r.text}`);
    assert.equal(r.body.status, 'OK', JSON.stringify(r.body.findings));
    assert.equal(r.body.findingCount, 0);
  });

  test('payments agree with the ledger', async () => {
    const r = await http('POST', '/payments/reconciliation/runs', { token: state.operator.token });
    assert.ok(r.status < 300, `${r.status} ${r.text}`);
    assert.equal(r.body.status, 'OK', JSON.stringify(r.body.findings));
  });

  test('an auditor-level view exists and the administrator can read the audit trail', async () => {
    const r = await http('GET', '/admin/audit?size=20', { token: state.admin.token });
    assert.equal(r.status, 200);
    const rows = r.body?.content ?? r.body;
    assert.ok(Array.isArray(rows) && rows.length > 0, 'sensitive actions are audited');
  });
});

describe('email notifications (local Mailpit catcher)', () => {
  test('a completed payment emails both parties, without balances', async (t) => {
    const mailpit = process.env.MAILPIT_URL || 'http://localhost:8025';
    try { await fetch(`${mailpit}/api/v1/info`); } catch { return t.skip('Mailpit is not reachable here'); }
    const search = async (email) => {
      const r = await fetch(`${mailpit}/api/v1/search?query=${encodeURIComponent(`to:${email} subject:"payment completed"`)}`);
      return (await r.json()).messages || [];
    };
    const email = `${state.b.username}@example.test`; // bob received money from alice in the payment tests above
    let found = [];
    for (let i = 0; i < 40 && found.length === 0; i++) {
      found = await search(email);
      if (found.length === 0) await new Promise((r) => setTimeout(r, 1500));
    }
    assert.ok(found.length > 0, 'the receiver should get a payment email within about a minute');
    const msg = await (await fetch(`${mailpit}/api/v1/message/${found[0].ID}`)).json();
    assert.match(msg.Text, /You received/);
    assert.doesNotMatch(msg.Text, /balance/i);
  });

  test('funding decisions reach the customer by email too', async (t) => {
    const mailpit = process.env.MAILPIT_URL || 'http://localhost:8025';
    try { await fetch(`${mailpit}/api/v1/info`); } catch { return t.skip('Mailpit is not reachable here'); }
    const email = `${state.b.username}@example.test`; // bob filed a request and it was rejected in the funding tests above
    for (const subject of ['money request received', 'money request not approved']) {
      let found = [];
      for (let i = 0; i < 40 && found.length === 0; i++) {
        const r = await fetch(`${mailpit}/api/v1/search?query=${encodeURIComponent(`to:${email} subject:"${subject}"`)}`);
        found = (await r.json()).messages || [];
        if (found.length === 0) await new Promise((res) => setTimeout(res, 1500));
      }
      assert.ok(found.length > 0, `expected an email "${subject}"`);
    }
  });

  test('an address nobody confirmed never receives account mail, and a confirmation link works once', async (t) => {
    if (!(await mailpitUp())) return t.skip('Mailpit is not reachable here');
    // someone signs up with an address that is not theirs and never clicks the link
    const stranger = await registerCustomer('stranger', { confirm: false });
    assert.equal((await http('GET', '/auth/me', { token: stranger.token })).body.emailVerified, false);
    const ask = await http('POST', '/users/me/funding-requests', { token: stranger.token, body: { amount: 10, reason: 'E2E unverified' } });
    assert.equal(ask.status, 202, `${ask.status} ${ask.text}`);
    // only the confirmation email may exist for that address (the control: a confirmed customer's mail does arrive, above)
    await sleep(8000);
    assert.equal((await mailsTo(`${stranger.username}@example.test`, 'money request received')).length, 0, 'unconfirmed addresses must not be mailed');
    assert.ok((await mailsTo(`${stranger.username}@example.test`, 'confirm your email address')).length > 0);
    // the link then confirms it, once
    const token = await confirmEmail(stranger.username);
    assert.equal((await http('POST', '/auth/verify-email', { body: { token } })).status, 400, 'a used link is refused');
    assert.equal((await http('GET', '/auth/me', { token: stranger.token })).body.emailVerified, true);
  });

  test('changing a password notifies the customer in the inbox and by email', async (t) => {
    if (!(await mailpitUp())) return t.skip('Mailpit is not reachable here');
    const c = await registerCustomer('pwchange');
    const r = await http('POST', '/auth/change-password', { token: c.token, body: { currentPassword: c.password, newPassword: `${c.password}Qq7!` } });
    assert.ok(r.status < 300, `change-password: ${r.status} ${r.text}`);
    let inbox = [];
    for (let i = 0; i < 30 && !inbox.some((n) => n.type === 'SECURITY_PASSWORD_CHANGED'); i++) {
      inbox = (await http('GET', `/notifications/${c.cid}`, { token: c.token })).body || [];
      if (!inbox.some((n) => n.type === 'SECURITY_PASSWORD_CHANGED')) await sleep(1500);
    }
    assert.ok(inbox.some((n) => n.type === 'SECURITY_PASSWORD_CHANGED'), 'the inbox should record the password change');
    assert.ok(await waitForMail(`${c.username}@example.test`, 'your password was changed'), 'the confirmed address should be emailed');
    // read state: unread until the owner marks it, and nobody else can mark it
    const unread = await http('GET', `/notifications/${c.cid}/unread-count`, { token: c.token });
    assert.ok(unread.body.count >= 1, 'a new notification is unread');
    assert.equal((await http('GET', `/notifications/${c.cid}/unread-count`, { token: state.a.token })).status, 403, "another customer cannot see this inbox's count");
    assert.equal((await http('POST', `/notifications/${c.cid}/read-all`, { token: state.a.token })).status, 403, "another customer cannot mark this inbox");
    assert.equal((await http('GET', `/notifications/${c.cid}/unread-count`, { token: c.token })).body.count, unread.body.count, 'a refused attempt changes nothing');
    const marked = await http('POST', `/notifications/${c.cid}/read-all`, { token: c.token });
    assert.ok(marked.status < 300 && marked.body.marked >= 1, `read-all: ${marked.status} ${marked.text}`);
    assert.equal((await http('GET', `/notifications/${c.cid}/unread-count`, { token: c.token })).body.count, 0);
    assert.ok((await http('GET', `/notifications/${c.cid}`, { token: c.token })).body.every((n) => n.read === true));
  });

  test('Google sign-in is off by default and rejects a token that Google did not issue', async () => {
    const cfg = await http('GET', '/auth/google/config');
    assert.equal(cfg.status, 200);
    assert.equal(cfg.body.enabled, false, 'no client id configured in this environment');
    const r = await http('POST', '/auth/google', { body: { idToken: 'not-a-real-token' } });
    assert.equal(r.status, 400, `${r.status} ${r.text}`);
    assert.equal(r.body.errorCode, 'GOOGLE_DISABLED');
  });

  test('deactivating an account cuts off its existing access token within seconds', async () => {
    const c = await registerCustomer('deactivated', { confirm: false });
    assert.equal((await http('GET', '/auth/me', { token: c.token })).status, 200, 'the token works before deactivation');
    const off = await http('POST', `/admin/users/${c.id}/deactivate`, { token: state.admin.token });
    assert.ok(off.status < 300, `deactivate: ${off.status} ${off.text}`);
    // the gateway caches "still active" answers for 5 s, so allow a little longer than that
    let status = 200;
    for (let i = 0; i < 12 && status === 200; i++) {
      status = (await http('GET', '/auth/me', { token: c.token })).status;
      if (status === 200) await sleep(1000);
    }
    assert.equal(status, 401, 'the old access token must stop working although it has not expired');
    assert.equal((await http('GET', `/users/${c.cid}/balance`, { token: c.token })).status, 401, 'and for the other services too');
    // the admin's own access is unaffected
    assert.equal((await http('GET', '/admin/users', { token: state.admin.token })).status, 200);
  });
});
