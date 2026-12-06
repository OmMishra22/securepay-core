import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { api, ApiError } from '../api/client';
import { useAuth } from '../auth/AuthContext';
import { CountUp } from '../components/CountUp';
import { formatMoney } from '../components/Money';
import { Rosette } from '../components/Rosette';
import { describeStatus } from '../lib/status';

interface Balance { balance: number; name: string }
interface Entry { id: number; direction: 'SENT' | 'RECEIVED'; counterpartyId: number; amount: number; state: string; createdAt: string }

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

function CopyId({ id }: { id: number }) {
  const [done, setDone] = useState(false);
  async function copy() {
    try { await navigator.clipboard.writeText(String(id)); setDone(true); setTimeout(() => setDone(false), 1600); } catch { /* clipboard unavailable: the ID is still on screen */ }
  }
  return <button type="button" className="chip" onClick={copy} aria-label={`Copy customer ID ${id}`}>{done ? 'Copied' : 'Copy'}</button>;
}

function Customer({ cid }: { cid: number }) {
  const balance = useLoad<Balance>(`/users/${cid}/balance`);
  const history = useLoad<Entry[]>(`/payments/user/${cid}`);
  const recent = history.state === 'ok' && Array.isArray(history.data) ? history.data.slice(0, 5) : [];
  return (
    <>
      <section className="note" aria-labelledby="bal">
        <Rosette className="note-rosette" rings={9} />
        <span className="foil" aria-hidden="true" />
        <div className="note-body">
          <h2 id="bal">Available balance</h2>
          {balance.state === 'loading' && <p className="big skeleton" aria-busy="true">Loading</p>}
          {balance.state === 'error' && <p className="form-error on-ink" role="alert">{balance.message}</p>}
          {balance.state === 'ok' && <p className="big"><CountUp value={Number(balance.data.balance)} /></p>}
          <div className="note-foot">
            <span>{balance.state === 'ok' && balance.data.name ? balance.data.name : 'Your account'}</span>
            <span className="idline">Customer ID <strong>{cid}</strong><CopyId id={cid} /></span>
          </div>
        </div>
      </section>

      <p className="actions-row">
        <Link className="primary button" to="/send">Send money</Link>
        <Link className="secondary button" to="/activity">View all activity</Link>
        <span className="hint">Share your customer ID so people can pay you.</span>
      </p>

      <section className="recent" aria-labelledby="act">
        <h2 id="act">Recent payments</h2>
        {history.state === 'loading' && <p className="muted">Loading…</p>}
        {history.state === 'error' && <p className="form-error" role="alert">{history.message}</p>}
        {history.state === 'ok' && recent.length === 0 && (
          <p className="empty">No payments yet. Once money moves in or out, it appears here.</p>
        )}
        {recent.length > 0 && (
          <ul className="entries">
            {recent.map((e) => {
              const s = describeStatus(e.state);
              const moved = e.state === 'COMPLETED';
              return (
                <li key={e.id}>
                  <span className={`dir ${e.direction === 'SENT' ? 'out' : 'in'}`} aria-hidden="true">{e.direction === 'SENT' ? '↗' : '↙'}</span>
                  <span className="what">
                    {e.direction === 'SENT' ? 'Sent to' : 'Received from'} customer {e.counterpartyId}
                    <time dateTime={e.createdAt}>{when(e.createdAt)}</time>
                  </span>
                  <span className={`badge ${s.tone}`}>{s.label}</span>
                  <span className={`money amt ${moved ? (e.direction === 'SENT' ? 'money-debit' : 'money-credit') : ''}`}>
                    {moved ? (e.direction === 'SENT' ? '−' : '+') : ''}{formatMoney(e.amount)}
                  </span>
                </li>
              );
            })}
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
          <p className="muted">Staff pages for your role appear in the menu as they become available to you.</p>
        </section>
      )}
    </>
  );
}
