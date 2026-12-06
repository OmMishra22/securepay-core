import { NavLink, Outlet, useNavigate } from 'react-router-dom';
import { useAuth } from '../auth/AuthContext';
import { NAV } from '../nav';

export function Shell() {
  const { claims, can, logout } = useAuth();
  const navigate = useNavigate();
  const groups = NAV.map((g) => ({ ...g, items: g.items.filter((i) => !i.permission || can(i.permission)) })).filter((g) => g.items.length);
  const restricted = claims?.mustChangePassword;

  return (
    <div className="shell">
      <a className="skip" href="#main">Skip to content</a>
      <aside className="rail">
        <div className="brand">
          <span className="brand-mark" aria-hidden="true" />
          <span>SecurePay</span>
        </div>
        <nav aria-label="Main">
          {groups.map((g) => (
            <div key={g.title} className="nav-group">
              <p className="nav-title">{g.title}</p>
              {g.items.map((i) => (
                <NavLink key={i.to} to={i.to} end className={({ isActive }) => (isActive ? 'nav-link active' : 'nav-link')}>
                  {i.label}
                </NavLink>
              ))}
            </div>
          ))}
        </nav>
        <div className="rail-foot">
          <p className="who">{claims?.username}</p>
          <p className="roles">{claims?.roles.join(', ').toLowerCase()}</p>
          <button className="link" onClick={async () => { await logout(); navigate('/login'); }}>Sign out</button>
        </div>
      </aside>
      <main id="main" className="sheet" tabIndex={-1}>
        {restricted && (
          <p className="notice" role="status">Choose a new password to unlock the rest of your account.</p>
        )}
        <Outlet />
      </main>
    </div>
  );
}
