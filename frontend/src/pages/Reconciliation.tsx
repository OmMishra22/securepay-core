import { useCallback, useEffect, useState } from 'react';
import { api, ApiError } from '../api/client';
import { useAuth } from '../auth/AuthContext';
import { FormError } from '../components/Field';
import { Forbidden } from '../components/Forbidden';
import { formatMoney } from '../components/Money';

interface Finding { checkCode: string; subjectRef?: string; transactionId?: number; expected: number | null; actual: number | null; detail: string }
interface Run { id: number; startedAt: string; finishedAt: string | null; triggeredBy: string; status: string; findingCount: number; findings: Finding[]; journalsChecked?: number; accountsChecked?: number; paymentsChecked?: number; unverified?: number; windowHours?: number }

const when = (iso: string | null) => (iso ? new Date(iso).toLocaleString('en-IN', { dateStyle: 'medium', timeStyle: 'short' }) : '—');
const tone = (s: string) => (s === 'OK' ? 'ok' : s === 'DISCREPANCIES' ? 'bad' : 'wait');
const label = (s: string) => ({ OK: 'All matched', DISCREPANCIES: 'Discrepancies found', INCOMPLETE: 'Incomplete: could not verify everything' }[s] ?? s.toLowerCase());

function Runs({ title, blurb, base, canRun }: { title: string; blurb: string; base: string; canRun: boolean }) {
  const [runs, setRuns] = useState<Run[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [open, setOpen] = useState<number | null>(null);

  const load = useCallback(async () => {
    try { setRuns(await api<Run[]>(`${base}?limit=10`)); setError(null); }
    catch (e) { setError(e instanceof ApiError ? e.message : 'Could not load runs.'); }
  }, [base]);
  useEffect(() => { void load(); }, [load]);

  async function start() {
    setBusy(true); setError(null);
    try { const r = await api<Run>(base, { method: 'POST' }); setOpen(r.findingCount ? r.id : null); await load(); }
    catch (e) { setError(e instanceof ApiError ? e.message : 'The check could not be started.'); }
    finally { setBusy(false); }
  }

  return (
    <section className="panel" aria-label={title}>
      <div className="run-head">
        <h2 className="grow" style={{ marginBottom: 0 }}>{title}</h2>
        {canRun && <button className="primary" disabled={busy} onClick={start}>{busy ? 'Checking…' : 'Run now'}</button>}
      </div>
      <p className="muted">{blurb}</p>
      <FormError message={error} />
      {!runs && !error && <p className="muted">Loading…</p>}
      {runs && runs.length === 0 && <p className="empty">No runs yet.</p>}
      {runs?.map((r) => (
        <div className="run" key={r.id}>
          <div className="run-head">
            <span className={`badge ${tone(r.status)}`}>{label(r.status)}</span>
            <span className="grow muted">{when(r.startedAt)} · by {r.triggeredBy}
              {r.journalsChecked !== undefined && ` · ${r.journalsChecked} journals, ${r.accountsChecked} accounts`}
              {r.paymentsChecked !== undefined && ` · ${r.paymentsChecked} payments${r.unverified ? `, ${r.unverified} unverified` : ''}`}</span>
            {r.findingCount > 0 && <button className="link" onClick={() => setOpen(open === r.id ? null : r.id)}>{open === r.id ? 'Hide' : 'Show'} {r.findingCount} finding{r.findingCount > 1 ? 's' : ''}</button>}
          </div>
          {open === r.id && (
            <div className="table-wrap">
              <table className="ledger">
                <thead><tr><th>Check</th><th>Subject</th><th className="num">Expected</th><th className="num">Actual</th><th>Detail</th></tr></thead>
                <tbody>{r.findings.map((f, i) => (
                  <tr key={i}><td>{f.checkCode}</td><td>{f.subjectRef ?? (f.transactionId ? `payment ${f.transactionId}` : '—')}</td>
                    <td className="num money">{f.expected === null ? '—' : formatMoney(f.expected)}</td><td className="num money">{f.actual === null ? '—' : formatMoney(f.actual)}</td><td>{f.detail}</td></tr>
                ))}</tbody>
              </table>
            </div>
          )}
        </div>
      ))}
    </section>
  );
}

export function Reconciliation() {
  const { can } = useAuth();
  if (!can('RECONCILIATION_READ')) return <Forbidden />;
  const run = can('RECONCILIATION_RUN');
  return (
    <>
      <header className="page-head"><h1>Reconciliation</h1></header>
      <Runs title="Ledger integrity" base="/ledger/reconciliation/runs" canRun={run}
        blurb="Checks that every journal balances, balances match their entries, and nothing has been altered." />
      <Runs title="Payments against the ledger" base="/payments/reconciliation/runs" canRun={run}
        blurb="Checks that every recent payment has exactly the ledger entries its status says it should. Anything it can’t verify is reported, never assumed fine." />
    </>
  );
}
