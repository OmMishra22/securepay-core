import { useCallback, useEffect, useState } from 'react';
import { api, ApiError } from '../api/client';
import { useDeepLink, useScrollTo } from '../lib/deeplink';
import { useAuth } from '../auth/AuthContext';
import { FormError } from '../components/Field';
import { Forbidden } from '../components/Forbidden';

interface Property { module: string; key: string; value: string; type: string; description: string; version: number; updatedBy: string; updatedAt: string }
interface Change { id: number; module: string; key: string; newValue: string; reason: string; status: string; maker: string; checker: string | null; decisionNote: string | null; createdAt: string; expiresAt: string | null }
interface History { id: number; oldValue: string | null; newValue: string; version: number; requestedBy: string | null; approvedBy: string | null; reason: string | null; createdAt: string }

const when = (iso: string | null) => (iso ? new Date(iso).toLocaleString('en-IN', { dateStyle: 'medium', timeStyle: 'short' }) : '—');
const msg = (e: unknown, f: string) => (e instanceof ApiError ? e.message : f);
const TONE: Record<string, string> = { PENDING: 'wait', APPROVED: 'ok', REJECTED: 'bad', EXPIRED: 'neutral' };
const FILTERS = ['PENDING', 'APPROVED', 'REJECTED', 'EXPIRED'];
const pid = (m: string, k: string) => `${m}/${k}`;

export function Configuration() {
  const { can, claims } = useAuth();
  const allowed = can('CONFIG_READ') || can('CONFIG_REQUEST') || can('CONFIG_APPROVE');
  const [props, setProps] = useState<Property[] | null>(null);
  const [changes, setChanges] = useState<Change[] | null>(null);
  const link = useDeepLink();
  const [status, setStatus] = useState(link.status && FILTERS.includes(link.status) ? link.status : 'PENDING');
  const [error, setError] = useState<string | null>(null);
  const [note, setNote] = useState<string | null>(null);
  const [editing, setEditing] = useState<string | null>(null);
  const [draft, setDraft] = useState({ value: '', reason: '' });
  const [history, setHistory] = useState<{ id: string; rows: History[] } | null>(null);
  const [reviewing, setReviewing] = useState<number | null>(link.id);
  const [decision, setDecision] = useState('');
  const [busy, setBusy] = useState(false);

  const loadProps = useCallback(async () => {
    if (!can('CONFIG_READ')) return setProps([]);
    try { setProps(await api<Property[]>('/config')); } catch (e) { setError(msg(e, 'Could not load parameters.')); }
  }, [can]);
  const loadChanges = useCallback(async () => {
    try { setChanges(await api<Change[]>(`/config/changes?status=${status}&size=50`)); } catch (e) { setError(msg(e, 'Could not load change requests.')); }
  }, [status]);
  useEffect(() => { if (allowed) void loadProps(); }, [allowed, loadProps]);
  useEffect(() => { if (allowed) void loadChanges(); }, [allowed, loadChanges]);
  useScrollTo('chg', link.id, changes !== null);
  if (!allowed) return <Forbidden />;

  async function run(fn: () => Promise<string>) {
    setBusy(true); setError(null); setNote(null);
    try { setNote(await fn()); } catch (e) { setError(msg(e, 'That did not work. Try again in a moment.')); }
    finally { setBusy(false); await Promise.all([loadProps(), loadChanges()]); }
  }

  const modules = [...new Set((props ?? []).map((p) => p.module))];
  return (
    <>
      <header className="page-head"><h1>Configuration</h1></header>
      <p className="muted lede-tight">Platform behaviour is driven by these parameters. A change is proposed by one person and applied only after a different approver accepts it. Every change is kept in the history.</p>
      {note && <p className="notice ok" role="status">{note}</p>}
      <FormError message={error} />

      {can('CONFIG_READ') && !props && <p className="muted">Loading…</p>}
      {modules.map((m) => (
        <section className="panel" key={m} aria-label={`${m} parameters`}>
          <h2>{m}</h2>
          <ul className="params">
            {props!.filter((p) => p.module === m).map((p) => {
              const id = pid(p.module, p.key);
              return (
                <li key={id}>
                  <div className="run-head">
                    <strong className="grow">{p.key}</strong>
                    <span className="badge neutral">{p.type.toLowerCase()}</span>
                    <code className="value">{p.value}</code>
                  </div>
                  <p className="muted" style={{ margin: '.2rem 0' }}>{p.description} · v{p.version}, last changed by {p.updatedBy} on {when(p.updatedAt)}</p>
                  <div className="actions">
                    {can('CONFIG_REQUEST') && <button className="secondary" onClick={() => { setEditing(editing === id ? null : id); setDraft({ value: p.value, reason: '' }); }}>Propose change</button>}
                    <button className="link" onClick={async () => {
                      if (history?.id === id) return setHistory(null);
                      try { setHistory({ id, rows: await api<History[]>(`/config/${p.module}/${p.key}/history`) }); } catch (e) { setError(msg(e, 'Could not load history.')); }
                    }}>{history?.id === id ? 'Hide history' : 'History'}</button>
                  </div>
                  {editing === id && (
                    <div className="decide">
                      <label htmlFor={`v-${id}`}>New value</label>
                      <input id={`v-${id}`} value={draft.value} maxLength={500} onChange={(e) => setDraft({ ...draft, value: e.target.value })} />
                      <label htmlFor={`r-${id}`}>Reason</label>
                      <textarea id={`r-${id}`} rows={2} maxLength={200} value={draft.reason} onChange={(e) => setDraft({ ...draft, reason: e.target.value })} />
                      <div className="actions">
                        <button className="primary" disabled={busy || !draft.value.trim() || !draft.reason.trim() || draft.value === p.value}
                          onClick={() => run(async () => { const c = await api<Change>('/config/changes', { method: 'POST', body: { module: p.module, key: p.key, value: draft.value.trim(), reason: draft.reason.trim() } }); setEditing(null); return `Change ${c.id} filed for ${p.key}. It takes effect only after a different approver accepts it.`; })}>
                          File change request
                        </button>
                        <button className="link" onClick={() => setEditing(null)}>Cancel</button>
                      </div>
                    </div>
                  )}
                  {history?.id === id && (
                    <ol className="timeline">
                      {history.rows.length === 0 && <li className="muted">No changes recorded since setup.</li>}
                      {history.rows.map((h) => (
                        <li key={h.id}><strong>{h.oldValue ?? '—'} → {h.newValue}</strong> · v{h.version}
                          <small>{when(h.createdAt)} · asked by {h.requestedBy ?? 'system'}{h.approvedBy ? `, approved by ${h.approvedBy}` : ''}</small>
                          {h.reason && <small>{h.reason}</small>}</li>
                      ))}
                    </ol>
                  )}
                </li>
              );
            })}
          </ul>
        </section>
      ))}

      <h2 style={{ margin: '1.6rem 0 .6rem' }}>Change requests</h2>
      <div className="tabs-inline" role="group" aria-label="Filter by status">
        {FILTERS.map((f) => <button key={f} className="secondary" aria-pressed={status === f} onClick={() => setStatus(f)}>{f.charAt(0) + f.slice(1).toLowerCase()}</button>)}
      </div>
      {changes && changes.length === 0 && <p className="empty">No {status.toLowerCase()} change requests.</p>}
      {changes && changes.length > 0 && (
        <ul className="entries approvals">
          {changes.map((c) => {
            const mine = c.maker === claims?.username;
            return (
              <li key={c.id} id={`chg-${c.id}`} className={c.id === link.id ? 'linked' : undefined} style={{ display: 'block' }}>
                <div className="run-head">
                  <strong className="grow">{c.key} → <code>{c.newValue}</code></strong>
                  <span className={`badge ${TONE[c.status] ?? 'neutral'}`}>{c.status.toLowerCase()}</span>
                </div>
                <p className="muted" style={{ margin: '.3rem 0' }}>“{c.reason}” · requested by {c.maker} on {when(c.createdAt)}</p>
                {c.checker && <p className="muted" style={{ margin: 0 }}>Decided by {c.checker}{c.decisionNote ? `: ${c.decisionNote}` : ''}</p>}
                {c.status === 'PENDING' && can('CONFIG_APPROVE') && (
                  reviewing === c.id ? (
                    <div className="decide">
                      <label htmlFor={`cn${c.id}`}>Note (required to reject)</label>
                      <textarea id={`cn${c.id}`} rows={2} maxLength={200} value={decision} onChange={(e) => setDecision(e.target.value)} />
                      <div className="actions">
                        <button className="primary" disabled={busy} onClick={() => run(async () => { await api(`/config/changes/${c.id}/approve`, { method: 'POST', body: { note: decision.trim() || undefined } }); setReviewing(null); setDecision(''); return `${c.key} is now ${c.newValue}.`; })}>Approve and apply</button>
                        <button className="secondary danger" disabled={busy || !decision.trim()} onClick={() => run(async () => { await api(`/config/changes/${c.id}/reject`, { method: 'POST', body: { note: decision.trim() } }); setReviewing(null); setDecision(''); return `Change ${c.id} rejected.`; })}>Reject</button>
                        <button className="link" onClick={() => setReviewing(null)}>Cancel</button>
                      </div>
                    </div>
                  ) : mine ? <p className="hint">You filed this request, so another approver must decide it.</p>
                    : <div className="actions"><button className="secondary" onClick={() => { setReviewing(c.id); setDecision(''); }}>Review</button></div>
                )}
              </li>
            );
          })}
        </ul>
      )}
    </>
  );
}
