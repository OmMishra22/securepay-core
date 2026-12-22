import { useCallback, useEffect, useRef, useState } from 'react';
import { Link, useLocation } from 'react-router-dom';
import { api } from '../api/client';
import { useAuth } from '../auth/AuthContext';
import { formatMoney } from './Money';

const POLL_MS = 30_000;
const SHOWN_PER_KIND = 5;

interface Item { key: string; label: string; detail: string; to: string }
interface Group { title: string; all: string; items: Item[] }

interface FundingRow { id: number; customerName: string | null; customerId: number; amount: number; maker: string }
interface ApprovalRow { id: number; requestType: string; transactionId: number; maker: string }
interface ChangeRow { id: number; key: string; newValue: string; maker: string }

/**
 * Staff bell: what is waiting for THIS person to decide. It is computed from the same lists the pages use (so the
 * server's permissions apply), leaves out requests the person made themselves, and each row opens its Review panel.
 */
export function WorkBell() {
  const { claims, can } = useAuth();
  const me = claims?.username;
  const canFunding = can('FUNDING_APPROVE');
  const canReverse = can('PAYMENT_REVERSE_APPROVE');
  const canConfig = can('CONFIG_APPROVE');
  const enabled = !!me && (canFunding || canReverse || canConfig);
  const [groups, setGroups] = useState<Group[]>([]);
  const [open, setOpen] = useState(false);
  const box = useRef<HTMLDivElement>(null);
  const location = useLocation();

  const refresh = useCallback(async () => {
    const theirs = <T extends { maker: string }>(rows: T[]) => rows.filter((r) => r.maker !== me);
    const next: Group[] = [];
    const jobs: Promise<void>[] = [];
    if (canFunding) {
      jobs.push((async () => {
        const [pending, approved] = await Promise.all([
          api<FundingRow[]>('/users/funding-requests?status=PENDING&size=50'),
          api<FundingRow[]>('/users/funding-requests?status=APPROVED&size=50'),
        ]);
        const items: Item[] = [
          ...theirs(pending).map((f) => ({ key: `f${f.id}`, label: `${formatMoney(f.amount)} for ${f.customerName ?? `customer ${f.customerId}`}`, detail: 'Money request to approve', to: `/ops/funding?open=${f.id}&status=PENDING` })),
          ...approved.map((f) => ({ key: `fa${f.id}`, label: `${formatMoney(f.amount)} for ${f.customerName ?? `customer ${f.customerId}`}`, detail: 'Approved, credit not confirmed', to: `/ops/funding?status=APPROVED` })),
        ];
        if (items.length) next.push({ title: 'Money requests', all: '/ops/funding', items });
      })());
    }
    if (canReverse) {
      jobs.push((async () => {
        const rows = theirs(await api<ApprovalRow[]>('/payments/approvals?status=PENDING&size=50'));
        if (rows.length) next.push({ title: 'Payment approvals', all: '/ops/approvals', items: rows.map((a) => ({ key: `a${a.id}`, label: `${a.requestType.toLowerCase().replace(/_/g, ' ')} for payment ${a.transactionId}`, detail: 'Waiting for a second person', to: `/ops/approvals?open=${a.id}&status=PENDING` })) });
      })());
    }
    if (canConfig) {
      jobs.push((async () => {
        const rows = theirs(await api<ChangeRow[]>('/config/changes?status=PENDING&size=50'));
        if (rows.length) next.push({ title: 'Setting changes', all: '/admin/config', items: rows.map((c) => ({ key: `c${c.id}`, label: `${c.key} → ${c.newValue}`, detail: 'Setting change to approve', to: `/admin/config?open=${c.id}&status=PENDING` })) });
      })());
    }
    // one failing list must not hide the others; keep what we had for the part that failed
    const results = await Promise.allSettled(jobs);
    if (results.every((r) => r.status === 'fulfilled')) setGroups(next);
    else if (next.length) setGroups(next);
  }, [me, canFunding, canReverse, canConfig]);

  useEffect(() => {
    if (!enabled) return;
    void refresh();
    const timer = setInterval(() => { if (document.visibilityState === 'visible') void refresh(); }, POLL_MS);
    return () => clearInterval(timer);
  }, [enabled, refresh]);

  useEffect(() => { setOpen(false); void (enabled && refresh()); }, [location.pathname, location.search]); // eslint-disable-line react-hooks/exhaustive-deps

  useEffect(() => {
    if (!open) return;
    const onDown = (e: MouseEvent) => { if (box.current && !box.current.contains(e.target as Node)) setOpen(false); };
    const onKey = (e: KeyboardEvent) => { if (e.key === 'Escape') setOpen(false); };
    document.addEventListener('mousedown', onDown);
    document.addEventListener('keydown', onKey);
    return () => { document.removeEventListener('mousedown', onDown); document.removeEventListener('keydown', onKey); };
  }, [open]);

  if (!enabled) return null;
  const total = groups.reduce((n, g) => n + g.items.length, 0);
  const label = total === 0 ? 'Work waiting for you: nothing' : `Work waiting for you: ${total}`;
  return (
    <div className="workbell" ref={box}>
      <button className="bell" aria-label={label} title={label} aria-expanded={open} aria-haspopup="true" onClick={() => setOpen(!open)}>
        <svg viewBox="0 0 24 24" width="20" height="20" aria-hidden="true" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round">
          <path d="M9 11l2 2 4-4" /><rect x="4" y="3" width="16" height="18" rx="2" />
        </svg>
        {total > 0 && <span className="bell-badge" aria-hidden="true">{total > 99 ? '99+' : total}</span>}
      </button>
      {open && (
        <div className="work-panel" role="region" aria-label="Work waiting for you">
          {total === 0 && <p className="muted" style={{ margin: 0 }}>Nothing is waiting for you.</p>}
          {groups.map((g) => (
            <section key={g.title}>
              <h3>{g.title} <span className="muted">({g.items.length})</span></h3>
              <ul>
                {g.items.slice(0, SHOWN_PER_KIND).map((i) => (
                  <li key={i.key}><Link to={i.to}><strong>{i.label}</strong><small>{i.detail}</small></Link></li>
                ))}
              </ul>
              {g.items.length > SHOWN_PER_KIND && <Link className="all" to={g.all}>See all {g.items.length}</Link>}
            </section>
          ))}
        </div>
      )}
    </div>
  );
}
