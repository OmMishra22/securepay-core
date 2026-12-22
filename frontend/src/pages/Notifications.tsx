import { useCallback, useEffect, useState } from 'react';
import { api, ApiError } from '../api/client';
import { useAuth } from '../auth/AuthContext';
import { FormError } from '../components/Field';
import { Forbidden } from '../components/Forbidden';
import { NOTIFICATIONS_CHANGED } from '../components/NotificationBell';

interface Notice { id: number; type: string; transactionId: number | null; message: string; createdAt: string; read: boolean }

const TITLE: Record<string, string> = {
  PAYMENT_COMPLETED: 'Payment completed',
  PAYMENT_FAILED: 'Payment not completed',
  PAYMENT_REVERSED: 'Payment reversed',
  PAYMENT_NEEDS_REVIEW: 'Payment under review',
  FUNDING_REQUESTED: 'Money request received',
  FUNDING_CREDITED: 'Money added',
  FUNDING_REJECTED: 'Money request not approved',
  SECURITY_PASSWORD_CHANGED: 'Password changed',
  SECURITY_PASSWORD_RESET: 'Password reset',
  SECURITY_ACCOUNT_DEACTIVATED: 'Account deactivated',
  SECURITY_ACCOUNT_ACTIVATED: 'Account reactivated',
};
const TONE = (t: string) => (t.startsWith('SECURITY_') ? 'bad' : t === 'PAYMENT_FAILED' || t === 'FUNDING_REJECTED' ? 'bad' : t === 'PAYMENT_NEEDS_REVIEW' ? 'wait' : 'ok');
const when = (iso: string) => new Date(iso).toLocaleString('en-IN', { dateStyle: 'medium', timeStyle: 'short' });

export function Notifications() {
  const { claims, can } = useAuth();
  const me = claims?.customerId ?? null;
  const allowed = can('NOTIFICATION_READ_OWN') && me !== null;
  const [rows, setRows] = useState<Notice[] | null>(null);
  const [error, setError] = useState<string | null>(null);

  const load = useCallback(async () => {
    try { setRows(await api<Notice[]>(`/notifications/${me}`)); setError(null); }
    catch (e) { setError(e instanceof ApiError ? e.message : 'Could not load your notifications.'); }
  }, [me]);
  useEffect(() => { if (allowed) void load(); }, [load, allowed]);
  if (!allowed) return <Forbidden />;

  async function mark(path: string) {
    try {
      await api(`/notifications/${me}/${path}`, { method: 'POST' });
      window.dispatchEvent(new Event(NOTIFICATIONS_CHANGED));   // update the bell as soon as the server has accepted it
      await load();
    } catch (e) { setError(e instanceof ApiError ? e.message : 'Could not update your notifications.'); }
  }
  const unread = rows?.filter((n) => !n.read).length ?? 0;

  return (
    <>
      <header className="page-head">
        <h1>Notifications</h1>
        <button className="secondary small" onClick={() => void mark('read-all')} disabled={unread === 0}>Mark all as read</button>
      </header>
      <p className="muted lede-tight">Payments, money requests and changes to your account. We also email confirmed addresses.</p>
      <FormError message={error} />
      {!rows && !error && <p className="muted">Loading…</p>}
      {rows && rows.length === 0 && <p className="empty">Nothing yet. Updates about your payments and account appear here.</p>}
      {rows && rows.length > 0 && (
        <ul className="entries approvals">
          {rows.map((n) => (
            <li key={n.id} style={{ display: 'block' }} className={n.read ? undefined : 'unread'}>
              <div className="run-head">
                <strong className="grow">{!n.read && <span className="sr-only">Unread: </span>}{TITLE[n.type] ?? 'Account update'}</strong>
                <span className={`badge ${TONE(n.type)}`}>{when(n.createdAt)}</span>
              </div>
              <p style={{ margin: '.3rem 0 0' }}>{n.message}</p>
              {!n.read && <button className="secondary small mark-one" onClick={() => void mark(`${n.id}/read`)}>Mark as read</button>}
            </li>
          ))}
        </ul>
      )}
    </>
  );
}
