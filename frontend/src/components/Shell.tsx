import { NavLink, Outlet, useNavigate } from 'react-router-dom';
import { useAuth } from '../auth/AuthContext';
import { NAV } from '../nav';
import { VerifyEmailBanner } from './VerifyEmailBanner';
import { NotificationBell } from './NotificationBell';
import { WorkBell } from './WorkBell';

export function Brand() {
  return (
    <span className="brand">
      <svg viewBox="0 0 32 32" width="28" height="28" aria-hidden="true">
        <rect width="32" height="32" rx="8" fill="var(--ink)" />
        <g fill="none" stroke="var(--paper)" strokeWidth="1">
          <ellipse cx="16" cy="16" rx="10" ry="4.5" />
          <ellipse cx="16" cy="16" rx="10" ry="4.5" transform="rotate(60 16 16)" />
          <ellipse cx="16" cy="16" rx="10" ry="4.5" transform="rotate(120 16 16)" />
        </g>
        <circle cx="16" cy="16" r="2.4" fill="var(--foil)" />
      </svg>
      <span>SecurePay</span>
    </span>
  );
}

export function Shell() {
  const { claims, can, logout } = useAuth();
  const navigate = useNavigate();
  const items = NAV.flatMap((g) => g.items).filter((i) => !i.permission || [i.permission].flat().some(can));
  const restricted = claims?.mustChangePassword;

  return (
    <div className="shell">
      <a className="skip" href="#main">Skip to content</a>
      <header className="topbar">
        <Brand />
        <nav aria-label="Main" className="tabs">
          {items.map((i) => (
            <NavLink key={i.to} to={i.to} end className={({ isActive }) => (isActive ? 'tab active' : 'tab')}>
              {i.label}
            </NavLink>
          ))}
        </nav>
        <div className="who">
          <WorkBell />
          <NotificationBell />
          <span className="avatar" aria-hidden="true">{(claims?.username ?? '?').slice(0, 1).toUpperCase()}</span>
          <span className="who-text"><strong>{claims?.username}</strong><small>{claims?.roles.join(', ').toLowerCase()}</small></span>
          <button className="link" onClick={async () => { await logout(); navigate('/login'); }}>Sign out</button>
        </div>
      </header>
      <main id="main" className="sheet" tabIndex={-1}>
        {restricted && <p className="notice" role="status">Choose a new password to unlock the rest of your account.</p>}
        <VerifyEmailBanner />
        <Outlet />
      </main>
      <footer className="assurance">
        Every payment is posted as balanced ledger entries that are never edited or deleted, and actions on your account are logged.
      </footer>
    </div>
  );
}
