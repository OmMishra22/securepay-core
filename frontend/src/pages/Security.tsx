import { useState, type FormEvent } from 'react';
import { useNavigate } from 'react-router-dom';
import { api, ApiError } from '../api/client';
import { useAuth } from '../auth/AuthContext';
import { Field, FormError } from '../components/Field';

export function Security() {
  const { claims, logout } = useAuth();
  const navigate = useNavigate();
  const [current, setCurrent] = useState('');
  const [next, setNext] = useState('');
  const [again, setAgain] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const mismatch = again.length > 0 && again !== next ? 'The two passwords do not match.' : null;

  async function submit(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      await api('/auth/change-password', { method: 'POST', body: { currentPassword: current, newPassword: next } });
      await logout();
      navigate('/login', { state: { notice: 'Password changed. Sign in with your new password.' } });
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'We could not change the password. Try again in a moment.');
    } finally {
      setBusy(false);
    }
  }

  return (
    <>
      <header className="page-head"><h1>Security</h1></header>
      {claims?.mustChangePassword && <p className="notice">Your administrator issued a temporary password. Replace it to continue.</p>}
      <form className="panel narrow" onSubmit={submit} noValidate>
        <h2>Change password</h2>
        <Field label="Current password" type="password" autoComplete="current-password" value={current} onChange={(e) => setCurrent(e.target.value)} required />
        <Field label="New password" type="password" autoComplete="new-password" hint="At least 12 characters; avoid common words." value={next} onChange={(e) => setNext(e.target.value)} required />
        <Field label="Repeat new password" type="password" autoComplete="new-password" error={mismatch} value={again} onChange={(e) => setAgain(e.target.value)} required />
        <FormError message={error} />
        <button className="primary" disabled={busy || !current || !next || next !== again}>{busy ? 'Saving…' : 'Change password'}</button>
        <p className="hint">You will be signed out and asked to sign in again.</p>
      </form>
    </>
  );
}
