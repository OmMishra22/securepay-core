import { useCallback, useEffect, useState } from 'react';
import { NavLink } from 'react-router-dom';
import { api } from '../api/client';
import { useAuth } from '../auth/AuthContext';

export const NOTIFICATIONS_CHANGED = 'sp:notifications-changed';
const POLL_MS = 30_000;

/** Bell with the number of unread notifications. Refreshes every 30 s while the tab is visible and when the inbox changes. */
export function NotificationBell() {
  const { claims, can } = useAuth();
  const cid = claims?.customerId ?? null;
  const enabled = cid !== null && can('NOTIFICATION_READ_OWN');
  const [count, setCount] = useState(0);

  const refresh = useCallback(async () => {
    try {
      const r = await api<{ count: number }>(`/notifications/${cid}/unread-count`);
      setCount(r.count);
    } catch { /* the bell is optional: keep the last number */ }
  }, [cid]);

  useEffect(() => {
    if (!enabled) return;
    void refresh();
    const timer = setInterval(() => { if (document.visibilityState === 'visible') void refresh(); }, POLL_MS);
    const onChange = () => { void refresh(); };
    window.addEventListener(NOTIFICATIONS_CHANGED, onChange);
    return () => { clearInterval(timer); window.removeEventListener(NOTIFICATIONS_CHANGED, onChange); };
  }, [enabled, refresh]);

  if (!enabled) return null;
  const label = count === 0 ? 'Notifications, none unread' : `Notifications, ${count} unread`;
  return (
    <NavLink to="/notifications" className="bell" aria-label={label} title={label}>
      <svg viewBox="0 0 24 24" width="20" height="20" aria-hidden="true" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round">
        <path d="M6 9a6 6 0 1 1 12 0c0 5 2 6.5 2 6.5H4S6 14 6 9" /><path d="M10 19a2 2 0 0 0 4 0" />
      </svg>
      {count > 0 && <span className="bell-badge" aria-hidden="true">{count > 99 ? '99+' : count}</span>}
    </NavLink>
  );
}
