import { useState, type FormEvent } from 'react';
import { Link, Navigate, useLocation, useNavigate } from 'react-router-dom';
import { ApiError } from '../api/client';
import { useAuth } from '../auth/AuthContext';
import { Field, FormError } from '../components/Field';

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
      <section className="auth-aside" aria-hidden="true">
        <h1>Every rupee,<br />accounted for.</h1>
        <p>Each payment is posted as a balanced pair of entries, and every entry stays on the record.</p>
        <table className="demo-ledger">
          <thead><tr><th>Entry</th><th>Debit</th><th>Credit</th></tr></thead>
          <tbody>
            <tr><td>Your account</td><td className="money">₹1,200.00</td><td /></tr>
            <tr><td>Recipient</td><td /><td className="money">₹1,200.00</td></tr>
            <tr className="sum"><td>Balance</td><td className="money money-total">₹1,200.00</td><td className="money money-total">₹1,200.00</td></tr>
          </tbody>
        </table>
      </section>
      <section className="auth-form">
        <form onSubmit={submit} noValidate>
          <h2>Sign in</h2>
          {state?.notice && <p className="notice" role="status">{state.notice}</p>}
          <Field label="Username" autoComplete="username" value={username} onChange={(e) => setUsername(e.target.value)} required autoFocus />
          <Field label="Password" type="password" autoComplete="current-password" value={password} onChange={(e) => setPassword(e.target.value)} required />
          <FormError message={error} />
          <button className="primary" disabled={busy || !username || !password}>{busy ? 'Signing in…' : 'Sign in'}</button>
          <p className="alt">New to SecurePay? <Link to="/register">Open an account</Link></p>
        </form>
      </section>
    </div>
  );
}
