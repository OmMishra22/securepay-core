import { useCallback, useEffect, useState } from 'react';
import { api, ApiError } from '../api/client';
import { useAuth } from '../auth/AuthContext';
import { formatMoney } from '../components/Money';
import { describeLine, type StatementLine } from '../lib/statement';
import { describeStatus, isInFlight } from '../lib/status';

interface Entry { id: number; direction: 'SENT' | 'RECEIVED'; counterpartyId: number; amount: number; state: string; createdAt: string }

const when = (iso: string) => new Date(iso).toLocaleString('en-IN', { dateStyle: 'medium', timeStyle: 'short' });

function Statement({ me }: { me: number }) {
  const [lines, setLines] = useState<StatementLine[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => {
    api<StatementLine[]>(`/users/${me}/statement?size=100`).then((d) => setLines(Array.isArray(d) ? d : [])).catch((e) => setError(e instanceof ApiError ? e.message : 'Could not load your statement.'));
  }, [me]);
  if (error) return <p className="form-error" role="alert">{error}</p>;
  if (!lines) return <p className="muted">Loading…</p>;
  if (lines.length === 0) return <p className="empty">Nothing has been posted to your account yet.</p>;
  return (
    <div className="panel table-wrap">
      <table className="ledger">
        <thead><tr><th>Date</th><th>Details</th><th className="num">Amount</th></tr></thead>
        <tbody>
          {lines.map((l) => {
            const d = describeLine(l);
            return (
              <tr key={l.entryId}>
                <td>{when(l.createdAt)}</td>
                <td>{d.title}{l.description && <><br /><span className="muted">{l.description}</span></>}</td>
                <td className={`num money ${d.credit ? 'money-credit' : 'money-debit'}`}>{d.credit ? '+' : '−'}{formatMoney(l.amount)}</td>
              </tr>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}

export function Activity() {
  const { claims } = useAuth();
  const me = claims?.customerId ?? 0;
  const [entries, setEntries] = useState<Entry[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [tab, setTab] = useState<'statement' | 'payments'>('statement');

  const load = useCallback(async () => {
    try {
      setEntries(await api<Entry[]>(`/payments/user/${me}`));
      setError(null);
    } catch (e) {
      setError(e instanceof ApiError ? e.message : 'Could not load your activity.');
    }
  }, [me]);

  useEffect(() => { void load(); }, [load]);

  // Payments that are still settling are re-checked every few seconds until they finish.
  const pending = entries?.some((e) => isInFlight(e.state)) ?? false;
  useEffect(() => {
    if (!pending) return;
    const t = setInterval(() => void load(), 5000);
    return () => clearInterval(t);
  }, [pending, load]);

  return (
    <>
      <header className="page-head"><h1>Activity</h1></header>
      <div className="tabs-inline" role="group" aria-label="View">
        <button className="secondary" aria-pressed={tab === 'statement'} onClick={() => setTab('statement')}>Statement</button>
        <button className="secondary" aria-pressed={tab === 'payments'} onClick={() => setTab('payments')}>Payment status</button>
      </div>
      {tab === 'statement' && <Statement me={me} />}
      {tab === 'payments' && <>
      {error && <p className="form-error" role="alert">{error}</p>}
      {!entries && !error && <p className="muted">Loading…</p>}
      {entries && entries.length === 0 && <p className="panel muted">No payments yet. Send money or ask someone to pay you with your customer ID {me}.</p>}
      {entries && entries.length > 0 && (
        <div className="panel table-wrap">
          <table className="ledger">
            <thead><tr><th>Date</th><th>Details</th><th>Status</th><th className="num">Amount</th></tr></thead>
            <tbody>
              {entries.map((e) => {
                const s = describeStatus(e.state);
                const moved = e.state === 'COMPLETED';
                const sign = e.direction === 'SENT' ? '−' : '+';
                return (
                  <tr key={e.id} className={e.state === 'FAILED' ? 'dim' : ''}>
                    <td>{when(e.createdAt)}</td>
                    <td>{e.direction === 'SENT' ? 'Sent to' : 'Received from'} customer {e.counterpartyId}<span className="muted"> · ref {e.id}</span></td>
                    <td><span className={`badge ${s.tone}`}>{s.label}</span></td>
                    <td className={`num money ${moved ? (e.direction === 'SENT' ? 'money-debit' : 'money-credit') : ''}`}>
                      {e.state === 'FAILED' ? <span className="muted">No money moved</span> : `${moved ? sign : ''}${formatMoney(e.amount)}`}
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      )}
      </>}
    </>
  );
}
