import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { api, ApiError } from '../api/client';
import { useAuth } from '../auth/AuthContext';
import { Money } from '../components/Money';

interface Balance { balance: number; name: string }
interface Note { id: number; type: string | null; transactionId: number | null; message: string; createdAt: string }

type Load<T> = { state: 'loading' } | { state: 'error'; message: string } | { state: 'ok'; data: T };

function useLoad<T>(path: string | null): Load<T> {
  const [result, setResult] = useState<Load<T>>({ state: 'loading' });
  useEffect(() => {
    if (!path) return;
    let live = true;
    setResult({ state: 'loading' });
    api<T>(path)
      .then((data) => live && setResult({ state: 'ok', data }))
      .catch((e) => live && setResult({ state: 'error', message: e instanceof ApiError ? e.message : 'Could not load this section.' }));
    return () => { live = false; };
  }, [path]);
  return result;
}

const when = (iso: string) => new Date(iso).toLocaleString('en-IN', { dateStyle: 'medium', timeStyle: 'short' });

function Customer({ cid }: { cid: number }) {
  const balance = useLoad<Balance>(`/users/${cid}/balance`);
  const notes = useLoad<Note[]>(`/notifications/${cid}`);
  return (
    <>
      <section className="carried" aria-labelledby="bal">
        <h2 id="bal">Balance carried forward</h2>
        {balance.state === 'loading' && <p className="muted">Loading…</p>}
        {balance.state === 'error' && <p className="form-error" role="alert">{balance.message}</p>}
        {balance.state === 'ok' && <p className="big"><Money value={balance.data.balance} total /></p>}
        <p className="hint">Your customer ID is <strong>{cid}</strong>. Share it so people can pay you.</p>
        <p className="quick"><Link to="/send">Send money</Link><Link to="/deposit">Add funds</Link><Link to="/activity">All activity</Link></p>
      </section>
      <section className="panel" aria-labelledby="act">
        <h2 id="act">Recent activity</h2>
        {notes.state === 'loading' && <p className="muted">Loading…</p>}
        {notes.state === 'error' && <p className="form-error" role="alert">{notes.message}</p>}
        {notes.state === 'ok' && notes.data.length === 0 && <p className="muted">Nothing yet. Payment updates will appear here.</p>}
        {notes.state === 'ok' && notes.data.length > 0 && (
          <ul className="entries">
            {notes.data.map((n) => (
              <li key={n.id}><span>{n.message}</span><time dateTime={n.createdAt}>{when(n.createdAt)}</time></li>
            ))}
          </ul>
        )}
      </section>
    </>
  );
}

export function Overview() {
  const { claims, can } = useAuth();
  const cid = claims?.customerId ?? null;
  const isCustomer = can('ACCOUNT_READ_OWN') && cid !== null;
  return (
    <>
      <header className="page-head"><h1>Overview</h1></header>
      {isCustomer ? (
        <Customer cid={cid} />
      ) : (
        <section className="panel">
          <h2>Signed in as {claims?.username}</h2>
          <p>Roles: {claims?.roles.join(', ').toLowerCase() || 'none'}.</p>
          <p className="muted">Pages for your role appear in the menu as they become available to you.</p>
        </section>
      )}
    </>
  );
}
