import { useState, type FormEvent } from 'react';
import { api, ApiError } from '../api/client';
import { useAuth } from '../auth/AuthContext';
import { Field, FormError } from '../components/Field';
import { Forbidden } from '../components/Forbidden';
import { formatMoney } from '../components/Money';
import { describeStatus } from '../lib/status';

interface Payment { id: number; fromUserId: number; toUserId: number; amount: number; state: string; correlationId: string | null; failureReason: string | null; compensationReason: string | null; attemptCount: number; nextAttemptAt: string | null; lastError: string | null; createdAt: string; updatedAt: string }
interface SagaEvent { id: number; fromState: string | null; toState: string; step: string | null; detail: string | null; actor: string | null; createdAt: string }

const when = (iso: string | null) => (iso ? new Date(iso).toLocaleString('en-IN', { dateStyle: 'medium', timeStyle: 'medium' }) : '—');
const msg = (e: unknown, f: string) => (e instanceof ApiError ? e.message : f);

export function Payments() {
  const { can } = useAuth();
  const [idText, setIdText] = useState('');
  const [payment, setPayment] = useState<Payment | null>(null);
  const [events, setEvents] = useState<SagaEvent[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [note, setNote] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [reason, setReason] = useState('');

  if (!can('PAYMENT_READ_ANY')) return <Forbidden />;

  async function load(id: number) {
    const [p, ev] = await Promise.all([api<Payment>(`/payments/${id}`), api<SagaEvent[]>(`/payments/${id}/events`)]);
    setPayment(p);
    setEvents(ev);
  }

  async function find(e: FormEvent) {
    e.preventDefault();
    setError(null); setNote(null); setPayment(null);
    const id = Number(idText);
    if (!Number.isInteger(id) || id <= 0) return setError('Enter the payment reference as a whole number.');
    setBusy(true);
    try { await load(id); }
    catch (err) { setError(err instanceof ApiError && err.status === 404 ? `No payment with reference ${id}.` : msg(err, 'Could not load the payment.')); }
    finally { setBusy(false); }
  }

  async function act(fn: () => Promise<string>) {
    setBusy(true); setError(null); setNote(null);
    try { setNote(await fn()); if (payment) await load(payment.id); }
    catch (err) { setError(msg(err, 'That did not work. Try again in a moment.')); }
    finally { setBusy(false); }
  }

  const s = payment ? describeStatus(payment.state) : null;
  return (
    <>
      <header className="page-head"><h1>Payments</h1></header>
      <form className="lookup" onSubmit={find}>
        <Field label="Payment reference" inputMode="numeric" autoComplete="off" value={idText} onChange={(e) => setIdText(e.target.value)} />
        <button className="primary" disabled={busy || !idText}>{busy && !payment ? 'Looking…' : 'Look up'}</button>
      </form>
      <FormError message={error} />
      {note && <p className="notice ok" role="status">{note}</p>}

      {payment && s && (
        <>
          <section className="panel" aria-label={`Payment ${payment.id}`}>
            <h2>Payment {payment.id} <span className={`badge ${s.tone}`}>{s.label}</span></h2>
            <dl className="facts">
              <div><dt>From customer</dt><dd>{payment.fromUserId}</dd></div>
              <div><dt>To customer</dt><dd>{payment.toUserId}</dd></div>
              <div><dt>Amount</dt><dd className="money">{formatMoney(payment.amount)}</dd></div>
              <div><dt>Created</dt><dd>{when(payment.createdAt)}</dd></div>
              <div><dt>Attempts</dt><dd>{payment.attemptCount}</dd></div>
              <div><dt>Next retry</dt><dd>{when(payment.nextAttemptAt)}</dd></div>
              <div><dt>Reference key</dt><dd>{payment.correlationId ?? '—'}</dd></div>
              {payment.failureReason && <div><dt>Failure reason</dt><dd>{payment.failureReason}</dd></div>}
              {payment.compensationReason && <div><dt>Reversal reason</dt><dd>{payment.compensationReason}</dd></div>}
              {payment.lastError && <div><dt>Last error</dt><dd>{payment.lastError}</dd></div>}
            </dl>

            {payment.state === 'MANUAL_REVIEW' && can('SAGA_MANUAL_RETRY') && (
              <div className="actions">
                <button className="secondary" disabled={busy} onClick={() => act(async () => { await api(`/payments/${payment.id}/manual-review/retry`, { method: 'POST' }); return 'Retry started. The payment will be re-checked against the ledger before anything is posted again.'; })}>Retry after review</button>
              </div>
            )}

            {payment.state === 'COMPLETED' && can('PAYMENT_REVERSE_REQUEST') && (
              <div className="decide">
                <label htmlFor="rev">Request a reversal</label>
                <textarea id="rev" rows={2} maxLength={200} value={reason} onChange={(e) => setReason(e.target.value)} placeholder="Why should this payment be reversed?" />
                <p className="hint">Nothing is reversed yet. A different finance approver must approve the request.</p>
                <div className="actions">
                  <button className="secondary danger" disabled={busy || !reason.trim()}
                    onClick={() => act(async () => { const a = await api<{ id: number }>(`/payments/${payment.id}/reverse`, { method: 'POST', body: { reason: reason.trim() } }); setReason(''); return `Reversal request ${a.id} filed. It now waits on Approvals.`; })}>
                    Submit reversal request
                  </button>
                </div>
              </div>
            )}
          </section>

          <section className="panel" aria-label="History">
            <h2>History</h2>
            {events.length === 0 && <p className="muted">No recorded steps.</p>}
            <ol className="timeline">
              {events.map((ev) => (
                <li key={ev.id}>
                  <strong>{ev.fromState ? `${ev.fromState} → ${ev.toState}` : ev.toState}</strong>{ev.step ? ` · ${ev.step}` : ''}
                  <small>{when(ev.createdAt)}{ev.actor ? ` · ${ev.actor}` : ''}</small>
                  {ev.detail && <small>{ev.detail}</small>}
                </li>
              ))}
            </ol>
          </section>
        </>
      )}
    </>
  );
}
