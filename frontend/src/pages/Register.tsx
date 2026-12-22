import { useState, type FormEvent } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { api, ApiError } from '../api/client';
import { Field, FormError } from '../components/Field';
import { GoogleSignIn } from '../components/GoogleSignIn';
import { Brand } from '../components/Shell';

export function Register() {
  const navigate = useNavigate();
  const [f, setF] = useState({ username: '', fullName: '', email: '', phone: '', password: '' });
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const set = (k: keyof typeof f) => (e: React.ChangeEvent<HTMLInputElement>) => setF({ ...f, [k]: e.target.value });

  async function submit(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      await api('/auth/register', { method: 'POST', anonymous: true, body: f });
      navigate('/login', { state: { notice: 'Your account is ready. Sign in to continue.' } });
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'We could not create the account. Try again in a moment.');
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="auth-page single">
      <section className="auth-form">
        <form onSubmit={submit} noValidate>
          <Brand />
          <h2>Open an account</h2>
          <Field label="Full name" autoComplete="name" value={f.fullName} onChange={set('fullName')} required />
          <Field label="Email" type="email" autoComplete="email" value={f.email} onChange={set('email')} required />
          <Field label="Phone" type="tel" autoComplete="tel" hint="Digits, spaces, + - and brackets only." value={f.phone} onChange={set('phone')} required />
          <Field label="Username" autoComplete="username" hint="Letters, numbers, dots, dashes and underscores." value={f.username} onChange={set('username')} required />
          <Field label="Password" type="password" autoComplete="new-password" hint="At least 12 characters; avoid common words." value={f.password} onChange={set('password')} required />
          <FormError message={error} />
          <button className="primary" disabled={busy}>{busy ? 'Creating account…' : 'Create account'}</button>
          <p className="alt">Already have an account? <Link to="/login">Sign in</Link></p>
        </form>
        <GoogleSignIn />
      </section>
    </div>
  );
}
