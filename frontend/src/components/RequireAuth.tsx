import { Navigate, Outlet, useLocation } from 'react-router-dom';
import { useAuth } from '../auth/AuthContext';

/** Signed-out visitors go to /login; accounts with a pending password change may only reach /security. */
export function RequireAuth() {
  const { ready, claims } = useAuth();
  const location = useLocation();
  if (!ready) return <p className="boot" role="status">Loading…</p>;
  if (!claims) return <Navigate to="/login" replace state={{ from: location.pathname }} />;
  if (claims.mustChangePassword && location.pathname !== '/security') return <Navigate to="/security" replace />;
  return <Outlet />;
}
