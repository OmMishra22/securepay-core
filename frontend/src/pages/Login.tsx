import { useState, type FormEvent } from 'react';
import { Link, Navigate, useLocation, useNavigate } from 'react-router-dom';
import { ApiError } from '../api/client';
import { useAuth } from '../auth/AuthContext';
import { Field, FormError } from '../components/Field';
import { Rosette } from '../components/Rosette';
import { GoogleSignIn } from '../components/GoogleSignIn';
import { Brand } from '../components/Shell';

export function Login() {
  const { login, claims, ready } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const state = location.state as { from?: string; notice?: string } | null;
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  if (ready && claims) return <Navigate to={claims.mustChangePassword ? '/security' : '/'} replace />;

  async function submit(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      await login(username.trim(), password);
      navigate(state?.from ?? '/', { replace: true });
    } catch (err) {
      setError(err instanceof ApiError && err.status !== 401 ? err.message : 'The username or password is not correct.');
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="auth-page">
      <section className="auth-aside">
        <Rosette className="hero-rosette" rings={10} spin />
        <div className="aside-copy">
          <Brand />
          <h1>Every payment leaves a record.</h1>
          <ul className="assurances">
            <li>Each payment is posted as a balanced pair of ledger entries.</li>
            <li>Ledger entries are never edited or deleted.</li>
            <li>Sign-ins are short-lived and every sensitive action is logged.</li>
          </ul>
        </div>
      </section>
      <section className="auth-form">
        <form onSubmit={submit} noValidate>
          <h2>Sign in</h2>
          <p className="lede">Welcome back. Your accounts are one step away.</p>
          {state?.notice && <p className="notice" role="status">{state.notice}</p>}
          <Field label="Username" autoComplete="username" value={username} onChange={(e) => setUsername(e.target.value)} required autoFocus />
          <Field label="Password" type="password" autoComplete="current-password" value={password} onChange={(e) => setPassword(e.target.value)} required />
          <FormError message={error} />
          <button className="primary" disabled={busy || !username || !password}>{busy ? 'Signing in…' : 'Sign in'}</button>
          <p className="alt">New to SecurePay? <Link to="/register">Open an account</Link></p>
        </form>
        <GoogleSignIn />
      </section>
    </div>
  );
}
