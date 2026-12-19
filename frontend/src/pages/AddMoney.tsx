import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { api, ApiError } from '../api/client';
import { useAuth } from '../auth/AuthContext';
import { Field, FormError } from '../components/Field';
import { Forbidden } from '../components/Forbidden';
import { formatMoney } from '../components/Money';
import { parseAmount } from '../lib/amount';

interface MyFunding { id: number; amount: number; reason: string; status: string; decisionNote: string | null; createdAt: string; decidedAt: string | null; postedAt: string | null; expiresAt: string | null }

const when = (iso: string | null) => (iso ? new Date(iso).toLocaleString('en-IN', { dateStyle: 'medium', timeStyle: 'short' }) : '—');
const TONE: Record<string, string> = { PENDING: 'wait', APPROVED: 'wait', POSTED: 'ok', REJECTED: 'bad', EXPIRED: 'neutral' };
const LABEL: Record<string, string> = { PENDING: 'Awaiting approval', APPROVED: 'Approved, adding to your account', POSTED: 'Added to your account', REJECTED: 'Rejected', EXPIRED: 'Expired' };
const msg = (e: unknown, f: string) => (e instanceof ApiError ? e.message : f);

export function AddMoney() {
  const { can } = useAuth();
  const allowed = can('FUNDING_REQUEST_OWN');
  const [rows, setRows] = useState<MyFunding[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [note, setNote] = useState<string | null>(null);
  const [form, setForm] = useState({ amount: '', reason: '' });
  const [formError, setFormError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const load = useCallback(async () => {
    try { setRows(await api<MyFunding[]>('/users/me/funding-requests?size=20')); setError(null); }
    catch (e) { setError(msg(e, 'Could not load your requests.')); }
  }, []);
  useEffect(() => { if (allowed) void load(); }, [load, allowed]);
  if (!allowed) return <Forbidden />;

  async function submit(e: FormEvent) {
    e.preventDefault();
    setFormError(null); setNote(null);
    const amount = parseAmount(form.amount);
    if (amount === null) return setFormError('Enter an amount between 0.01 and 999,999.99, with at most two decimals.');
    if (!form.reason.trim()) return setFormError('Say what the money is for.');
    setBusy(true);
    try {
      const f = await api<MyFunding>('/users/me/funding-requests', { method: 'POST', body: { amount, reason: form.reason.trim() } });
      setNote(`Request for ${formatMoney(f.amount)} sent. Nothing is added to your account until an approver approves it.`);
      setForm({ amount: '', reason: '' });
      await load();
    } catch (err) { setFormError(msg(err, 'We could not send the request.')); }
    finally { setBusy(false); }
  }

  return (
    <>
      <header className="page-head"><h1>Add money</h1></header>
      <p className="muted lede-tight">Ask for money to be added to your account. A member of our team reviews each request, and the money appears here once it is approved.</p>
      <form className="panel" onSubmit={submit} noValidate aria-label="Request money">
        <h2>New request</h2>
        <div className="two-col">
          <Field label="Amount (INR)" inputMode="decimal" autoComplete="off" value={form.amount} onChange={(e) => setForm({ ...form, amount: e.target.value })} />
          <Field label="What is it for?" autoComplete="off" maxLength={200} value={form.reason} onChange={(e) => setForm({ ...form, reason: e.target.value })} />
        </div>
        <FormError message={formError} />
        <button className="primary" disabled={busy || !form.amount}>{busy ? 'Sending…' : 'Send request'}</button>
      </form>

      {note && <p className="notice ok" role="status">{note}</p>}
      <h2>Your requests</h2>
      <FormError message={error} />
      {!rows && !error && <p className="muted">Loading…</p>}
      {rows && rows.length === 0 && <p className="empty">You have not asked for any money yet.</p>}
      {rows && rows.length > 0 && (
        <ul className="entries approvals">
          {rows.map((f) => (
            <li key={f.id} style={{ display: 'block' }}>
              <div className="run-head">
                <strong className="grow">{formatMoney(f.amount)}</strong>
                <span className={`badge ${TONE[f.status] ?? 'neutral'}`}>{LABEL[f.status] ?? f.status}</span>
              </div>
              <p className="muted" style={{ margin: '.3rem 0' }}>“{f.reason}” · sent {when(f.createdAt)}{f.status === 'PENDING' && f.expiresAt ? ` · expires ${when(f.expiresAt)}` : ''}</p>
              {f.status === 'REJECTED' && f.decisionNote && <p className="muted" style={{ margin: 0 }}>Reason given: {f.decisionNote}</p>}
              {f.status === 'POSTED' && <p className="muted" style={{ margin: 0 }}>Added {when(f.postedAt)}</p>}
            </li>
          ))}
        </ul>
      )}
    </>
  );
}
