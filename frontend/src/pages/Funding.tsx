import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { api, ApiError } from '../api/client';
import { useAuth } from '../auth/AuthContext';
import { Field, FormError } from '../components/Field';
import { Forbidden } from '../components/Forbidden';
import { formatMoney } from '../components/Money';
import { parseAmount } from '../lib/amount';
import { useDeepLink, useScrollTo } from '../lib/deeplink';

interface Funding { id: number; customerId: number; customerName: string | null; amount: number; reason: string; status: string; maker: string; checker: string | null; decisionNote: string | null; createdAt: string; postedAt: string | null; expiresAt: string | null }

const when = (iso: string | null) => (iso ? new Date(iso).toLocaleString('en-IN', { dateStyle: 'medium', timeStyle: 'short' }) : '—');
const FILTERS = ['PENDING', 'APPROVED', 'POSTED', 'REJECTED', 'EXPIRED'];
const TONE: Record<string, string> = { PENDING: 'wait', APPROVED: 'wait', POSTED: 'ok', REJECTED: 'bad', EXPIRED: 'neutral' };
const LABEL: Record<string, string> = { PENDING: 'Awaiting approval', APPROVED: 'Approved, credit not confirmed', POSTED: 'Credited', REJECTED: 'Rejected', EXPIRED: 'Expired' };
const msg = (e: unknown, f: string) => (e instanceof ApiError ? e.message : f);

export function Funding() {
  const { can, claims } = useAuth();
  const canRequest = can('FUNDING_REQUEST');
  const canDecide = can('FUNDING_APPROVE');
  const link = useDeepLink();
  const [status, setStatus] = useState(link.status && FILTERS.includes(link.status) ? link.status : 'PENDING');
  const [rows, setRows] = useState<Funding[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [note, setNote] = useState<string | null>(null);
  const [form, setForm] = useState({ customerId: '', amount: '', reason: '' });
  const [formError, setFormError] = useState<string | null>(null);
  const [open, setOpen] = useState<number | null>(link.id);
  const [decision, setDecision] = useState('');
  const [busy, setBusy] = useState(false);

  const load = useCallback(async () => {
    try { setRows(await api<Funding[]>(`/users/funding-requests?status=${status}&size=50`)); setError(null); }
    catch (e) { setError(msg(e, 'Could not load funding requests.')); }
  }, [status]);
  useEffect(() => { if (canRequest || canDecide) void load(); }, [load, canRequest, canDecide]);
  useScrollTo('fund', link.id, rows !== null);
  if (!canRequest && !canDecide) return <Forbidden />;

  async function submit(e: FormEvent) {
    e.preventDefault();
    setFormError(null); setNote(null);
    const customerId = Number(form.customerId);
    const amount = parseAmount(form.amount);
    if (!Number.isInteger(customerId) || customerId <= 0) return setFormError('Enter the customer ID as a whole number.');
    if (amount === null) return setFormError('Enter an amount between 0.01 and 999,999.99, with at most two decimals.');
    if (!form.reason.trim()) return setFormError('Say why this credit is being made.');
    setBusy(true);
    try {
      const f = await api<Funding>('/users/funding-requests', { method: 'POST', body: { customerId, amount, reason: form.reason.trim() } });
      setNote(`Request ${f.id} filed to credit ${formatMoney(f.amount)} to ${f.customerName ?? `customer ${f.customerId}`}. Nothing is credited until a different approver approves it.`);
      setForm({ customerId: '', amount: '', reason: '' });
      setStatus('PENDING');
      await load();
    } catch (err) { setFormError(msg(err, 'We could not file the request.')); }
    finally { setBusy(false); }
  }

  async function act(f: Funding, verb: 'approve' | 'reject' | 'complete') {
    setBusy(true); setError(null); setNote(null);
    try {
      await api(`/users/funding-requests/${f.id}/${verb}`, { method: 'POST', body: verb === 'complete' ? undefined : { note: decision.trim() || undefined } });
      setNote(verb === 'reject' ? `Request ${f.id} rejected.` : `${formatMoney(f.amount)} credited to ${f.customerName ?? `customer ${f.customerId}`}.`);
      setOpen(null); setDecision('');
    } catch (err) { setError(msg(err, 'That did not work. Try again in a moment.')); }
    finally { setBusy(false); await load(); }
  }

  return (
    <>
      <header className="page-head"><h1>Funding</h1></header>
      <p className="muted lede-tight">Credits to customer accounts need two people: one proposes, a different one approves. The credit is posted to the ledger once.</p>

      {canRequest && (
        <form className="panel" onSubmit={submit} noValidate aria-label="Request a credit">
          <h2>Request a credit</h2>
          <div className="two-col">
            <Field label="Customer ID" inputMode="numeric" autoComplete="off" value={form.customerId} onChange={(e) => setForm({ ...form, customerId: e.target.value })} />
            <Field label="Amount (INR)" inputMode="decimal" autoComplete="off" value={form.amount} onChange={(e) => setForm({ ...form, amount: e.target.value })} />
          </div>
          <Field label="Reason" autoComplete="off" maxLength={200} value={form.reason} onChange={(e) => setForm({ ...form, reason: e.target.value })} />
          <FormError message={formError} />
          <button className="primary" disabled={busy || !form.customerId || !form.amount}>{busy ? 'Filing…' : 'File request'}</button>
        </form>
      )}

      {note && <p className="notice ok" role="status">{note}</p>}
      <div className="tabs-inline" role="group" aria-label="Filter by status">
        {FILTERS.map((f) => <button key={f} className="secondary" aria-pressed={status === f} onClick={() => setStatus(f)}>{f.charAt(0) + f.slice(1).toLowerCase()}</button>)}
      </div>
      <FormError message={error} />
      {!rows && !error && <p className="muted">Loading…</p>}
      {rows && rows.length === 0 && <p className="empty">No {status.toLowerCase()} requests.</p>}
      {rows && rows.length > 0 && (
        <ul className="entries approvals">
          {rows.map((f) => {
            const mine = f.maker === claims?.username;
            return (
              <li key={f.id} id={`fund-${f.id}`} className={f.id === link.id ? 'linked' : undefined} style={{ display: 'block' }}>
                <div className="run-head">
                  <strong className="grow">{formatMoney(f.amount)} to {f.customerName ?? 'customer'} <span className="muted">(ID {f.customerId})</span></strong>
                  <span className={`badge ${TONE[f.status] ?? 'neutral'}`}>{LABEL[f.status] ?? f.status}</span>
                </div>
                <p className="muted" style={{ margin: '.3rem 0' }}>“{f.reason}” · requested by {f.maker} on {when(f.createdAt)}{f.status === 'PENDING' && f.expiresAt ? ` · expires ${when(f.expiresAt)}` : ''}</p>
                {f.checker && <p className="muted" style={{ margin: 0 }}>Decided by {f.checker}{f.decisionNote ? `: ${f.decisionNote}` : ''}{f.postedAt ? ` · credited ${when(f.postedAt)}` : ''}</p>}

                {f.status === 'PENDING' && canDecide && (
                  open === f.id ? (
                    <div className="decide">
                      <label htmlFor={`fn${f.id}`}>Note (required to reject)</label>
                      <textarea id={`fn${f.id}`} rows={2} maxLength={200} value={decision} onChange={(e) => setDecision(e.target.value)} />
                      <div className="actions">
                        <button className="primary" disabled={busy} onClick={() => act(f, 'approve')}>Approve and credit</button>
                        <button className="secondary danger" disabled={busy || !decision.trim()} onClick={() => act(f, 'reject')}>Reject</button>
                        <button className="link" onClick={() => setOpen(null)}>Cancel</button>
                      </div>
                    </div>
                  ) : mine ? <p className="hint">You filed this request, so another approver must decide it.</p>
                    : <div className="actions"><button className="secondary" onClick={() => { setOpen(f.id); setDecision(''); }}>Review</button></div>
                )}

                {f.status === 'APPROVED' && canDecide && (
                  <div className="actions">
                    <button className="primary" disabled={busy} onClick={() => act(f, 'complete')}>Confirm credit</button>
                    <span className="hint">The credit has not been confirmed yet. Repeating this is safe and can never credit twice.</span>
                  </div>
                )}
              </li>
            );
          })}
        </ul>
      )}
    </>
  );
}
