import { useEffect, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { api, ApiError } from '../api/client';
import { useAuth } from '../auth/AuthContext';
import { Field, FormError } from './Field';

interface GoogleId {
  initialize(c: { client_id: string; callback: (r: { credential: string }) => void }): void;
  renderButton(el: HTMLElement, o: Record<string, unknown>): void;
}
declare global {
  interface Window { google?: { accounts: { id: GoogleId } } }
}

const SCRIPT = 'https://accounts.google.com/gsi/client';

function loadScript(): Promise<void> {
  if (window.google) return Promise.resolve();
  return new Promise((resolve, reject) => {
    const existing = document.querySelector(`script[src="${SCRIPT}"]`);
    const s = existing ?? Object.assign(document.createElement('script'), { src: SCRIPT, async: true });
    s.addEventListener('load', () => resolve());
    s.addEventListener('error', () => reject(new Error('Google sign-in could not be loaded')));
    if (!existing) document.head.appendChild(s);
  });
}

/** "Continue with Google": signs in, or creates the account on first use. Hidden unless the server has it enabled. */
export function GoogleSignIn() {
  const { loginWithGoogle } = useAuth();
  const navigate = useNavigate();
  const holder = useRef<HTMLDivElement>(null);
  const [enabled, setEnabled] = useState(false);
  const [pending, setPending] = useState<string | null>(null);   // Google token waiting for a phone number
  const [phone, setPhone] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function attempt(token: string, phoneNumber?: string) {
    setBusy(true);
    setError(null);
    try {
      await loginWithGoogle(token, phoneNumber);
      navigate('/', { replace: true });
    } catch (err) {
      if (err instanceof ApiError && err.code === 'PHONE_REQUIRED') setPending(token);
      else setError(err instanceof ApiError ? err.message : 'Google sign-in did not work. Try again.');
    } finally {
      setBusy(false);
    }
  }

  useEffect(() => {
    let cancelled = false;
    (async () => {
      try {
        const cfg = await api<{ enabled: boolean; clientId: string }>('/auth/google/config', { anonymous: true });
        if (cancelled || !cfg.enabled) return;
        await loadScript();
        if (cancelled || !window.google || !holder.current) return;
        window.google.accounts.id.initialize({ client_id: cfg.clientId, callback: (r) => void attempt(r.credential) });
        window.google.accounts.id.renderButton(holder.current, { theme: 'outline', size: 'large', text: 'continue_with', width: 320 });
        setEnabled(true);
      } catch {
        /* Google sign-in is optional; the password form keeps working */
      }
    })();
    return () => { cancelled = true; };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  return (
    <div className="google-signin" hidden={!enabled && !pending}>
      {!pending && <p className="or-divider"><span>or</span></p>}
      {pending ? (
        <form onSubmit={(e) => { e.preventDefault(); void attempt(pending, phone); }} noValidate>
          <p className="lede">Your Google account is confirmed. Add a phone number to finish creating your SecurePay account.</p>
          <Field label="Phone number" type="tel" autoComplete="tel" value={phone} onChange={(e) => setPhone(e.target.value)} required />
          <FormError message={error} />
          <button className="primary" disabled={busy || !phone.trim()}>{busy ? 'Creating…' : 'Create my account'}</button>
        </form>
      ) : (
        <>
          <div ref={holder} className="google-button" />
          <FormError message={error} />
        </>
      )}
    </div>
  );
}
