import { useCallback, useEffect, useState } from 'react';
import { api, ApiError } from '../api/client';
import { useAuth } from '../auth/AuthContext';
import { useDeepLink, useScrollTo } from '../lib/deeplink';
import { FormError } from '../components/Field';
import { Forbidden } from '../components/Forbidden';

interface Approval { id: number; requestType: string; transactionId: number; reason: string; status: string; maker: string; checker: string | null; decisionNote: string | null; createdAt: string; decidedAt: string | null; expiresAt: string | null }

const when = (iso: string | null) => (iso ? new Date(iso).toLocaleString('en-IN', { dateStyle: 'medium', timeStyle: 'short' }) : '—');
const TONE: Record<string, string> = { PENDING: 'wait', APPROVED: 'ok', REJECTED: 'bad', EXPIRED: 'neutral' };
const FILTERS = ['PENDING', 'APPROVED', 'REJECTED', 'EXPIRED'];

export function Approvals() {
  const { can, claims } = useAuth();
  const link = useDeepLink();
  const [status, setStatus] = useState(link.status && FILTERS.includes(link.status) ? link.status : 'PENDING');
  const [rows, setRows] = useState<Approval[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [note, setNote] = useState<string | null>(null);
  const [open, setOpen] = useState<number | null>(link.id);
  const [decision, setDecision] = useState('');
  const [busy, setBusy] = useState(false);
  const allowed = can('PAYMENT_REVERSE_REQUEST') || can('PAYMENT_REVERSE_APPROVE');

  const load = useCallback(async () => {
    try { setRows(await api<Approval[]>(`/payments/approvals?status=${status}&size=50`)); setError(null); }
    catch (e) { setError(e instanceof ApiError ? e.message : 'Could not load approvals.'); }
  }, [status]);
  useEffect(() => { if (allowed) void load(); }, [load, allowed]);
  useScrollTo('appr', link.id, rows !== null);
  if (!allowed) return <Forbidden />;

  async function decide(a: Approval, verb: 'approve' | 'reject') {
    setBusy(true); setError(null); setNote(null);
    try {
      await api(`/payments/approvals/${a.id}/${verb}`, { method: 'POST', body: { note: decision.trim() || undefined } });
      setNote(verb === 'approve' ? `Request ${a.id} approved. The reversal is now being carried out.` : `Request ${a.id} rejected.`);
      setOpen(null); setDecision('');
      await load();
    } catch (e) { setError(e instanceof ApiError ? e.message : 'That did not work. Try again in a moment.'); }
    finally { setBusy(false); }
  }

  return (
    <>
      <header className="page-head"><h1>Approvals</h1></header>
      <p className="muted lede-tight">Sensitive actions need two people. The person who asks cannot approve their own request.</p>
      <div className="tabs-inline" role="group" aria-label="Filter by status">
        {FILTERS.map((f) => <button key={f} className="secondary" aria-pressed={status === f} onClick={() => setStatus(f)}>{f.charAt(0) + f.slice(1).toLowerCase()}</button>)}
      </div>
      {note && <p className="notice ok" role="status">{note}</p>}
      <FormError message={error} />
      {!rows && !error && <p className="muted">Loading…</p>}
      {rows && rows.length === 0 && <p className="empty">Nothing {status.toLowerCase()} right now.</p>}
      {rows && rows.length > 0 && (
        <ul className="entries approvals">
          {rows.map((a) => {
            const mine = a.maker === claims?.username;
            return (
              <li key={a.id} id={`appr-${a.id}`} className={a.id === link.id ? 'linked' : undefined} style={{ display: 'block' }}>
                <div className="run-head">
                  <strong className="grow">Reverse payment {a.transactionId}</strong>
                  <span className={`badge ${TONE[a.status] ?? 'neutral'}`}>{a.status.toLowerCase()}</span>
                </div>
                <p className="muted" style={{ margin: '.3rem 0' }}>“{a.reason}” · requested by {a.maker} on {when(a.createdAt)}{a.expiresAt && a.status === 'PENDING' ? ` · expires ${when(a.expiresAt)}` : ''}</p>
                {a.checker && <p className="muted" style={{ margin: 0 }}>{a.status === 'APPROVED' ? 'Approved' : 'Decided'} by {a.checker}{a.decisionNote ? `: ${a.decisionNote}` : ''}</p>}
                {a.status === 'PENDING' && can('PAYMENT_REVERSE_APPROVE') && (
                  open === a.id ? (
                    <div className="decide">
                      <label htmlFor={`n${a.id}`}>Note (required to reject)</label>
                      <textarea id={`n${a.id}`} rows={2} maxLength={200} value={decision} onChange={(e) => setDecision(e.target.value)} />
                      <div className="actions">
                        <button className="primary" disabled={busy} onClick={() => decide(a, 'approve')}>Approve reversal</button>
                        <button className="secondary danger" disabled={busy || !decision.trim()} onClick={() => decide(a, 'reject')}>Reject</button>
                        <button className="link" onClick={() => setOpen(null)}>Cancel</button>
                      </div>
                    </div>
                  ) : mine ? <p className="hint">You filed this request, so another approver must decide it.</p>
                    : <div className="actions"><button className="secondary" onClick={() => { setOpen(a.id); setDecision(''); }}>Review</button></div>
                )}
              </li>
            );
          })}
        </ul>
      )}
    </>
  );
}
