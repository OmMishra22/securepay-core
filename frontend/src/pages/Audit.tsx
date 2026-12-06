import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { api, ApiError } from '../api/client';
import { useAuth } from '../auth/AuthContext';
import { Forbidden } from '../components/Forbidden';

interface Entry { id: number; actor: string | null; action: string; target: string | null; outcome: string; detail: string | null; ip: string | null; createdAt: string }
interface Page { content: Entry[]; totalPages: number; number: number; totalElements: number }

const when = (iso: string) => new Date(iso).toLocaleString('en-IN', { dateStyle: 'medium', timeStyle: 'medium' });

export function Audit() {
  const { can } = useAuth();
  const [filters, setFilters] = useState({ actor: '', action: '', outcome: '' });
  const [applied, setApplied] = useState(filters);
  const [page, setPage] = useState(0);
  const [data, setData] = useState<Page | null>(null);
  const [error, setError] = useState<string | null>(null);

  const load = useCallback(async () => {
    const q = new URLSearchParams({ page: String(page), size: '50' });
    (Object.keys(applied) as (keyof typeof applied)[]).forEach((k) => applied[k].trim() && q.set(k, applied[k].trim()));
    try { setData(await api<Page>(`/admin/audit?${q}`)); setError(null); }
    catch (e) { setError(e instanceof ApiError ? e.message : 'Could not load the audit log.'); }
  }, [page, applied]);
  useEffect(() => { if (can('AUDIT_READ')) void load(); }, [load, can]);

  if (!can('AUDIT_READ')) return <Forbidden />;
  const submit = (e: FormEvent) => { e.preventDefault(); setPage(0); setApplied(filters); };

  return (
    <>
      <header className="page-head"><h1>Audit log</h1></header>
      <p className="muted lede-tight">Append-only: entries cannot be edited or deleted, even by administrators.</p>
      <form className="filters" onSubmit={submit}>
        {(['actor', 'action', 'outcome'] as const).map((k) => (
          <label key={k}>{k[0].toUpperCase() + k.slice(1)}
            <input value={filters[k]} onChange={(e) => setFilters({ ...filters, [k]: e.target.value })} placeholder={k === 'outcome' ? 'SUCCESS or FAILURE' : ''} />
          </label>
        ))}
        <button className="secondary">Apply</button>
      </form>
      {error && <p className="form-error" role="alert">{error}</p>}
      {!data && !error && <p className="muted">Loading…</p>}
      {data && data.content.length === 0 && <p className="empty">No entries match.</p>}
      {data && data.content.length > 0 && (
        <div className="panel table-wrap">
          <table className="ledger">
            <thead><tr><th>When</th><th>Who</th><th>Action</th><th>Target</th><th>Outcome</th></tr></thead>
            <tbody>
              {data.content.map((e) => (
                <tr key={e.id}>
                  <td>{when(e.createdAt)}</td>
                  <td>{e.actor ?? '—'}<br /><span className="muted">{e.ip ?? ''}</span></td>
                  <td>{e.action}{e.detail && <><br /><span className="muted">{e.detail}</span></>}</td>
                  <td>{e.target ?? '—'}</td>
                  <td><span className={`badge ${e.outcome === 'SUCCESS' ? 'ok' : 'bad'}`}>{e.outcome.toLowerCase()}</span></td>
                </tr>
              ))}
            </tbody>
          </table>
          <div className="pager">
            <button className="secondary" disabled={page === 0} onClick={() => setPage(page - 1)}>Newer</button>
            <span className="muted">Page {data.number + 1} of {Math.max(data.totalPages, 1)} · {data.totalElements} entries</span>
            <button className="secondary" disabled={page + 1 >= data.totalPages} onClick={() => setPage(page + 1)}>Older</button>
          </div>
        </div>
      )}
    </>
  );
}
