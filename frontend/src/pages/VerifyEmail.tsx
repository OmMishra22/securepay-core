import { useEffect, useRef, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { api, ApiError } from '../api/client';
import { Brand } from '../components/Shell';

type State = { kind: 'working' } | { kind: 'done' } | { kind: 'failed'; message: string };

export function VerifyEmail() {
  const [params] = useSearchParams();
  const token = params.get('token');
  const [state, setState] = useState<State>(token ? { kind: 'working' } : { kind: 'failed', message: 'This link is incomplete. Open the link from your email again.' });
  const started = useRef(false);

  useEffect(() => {
    if (!token || started.current) return; // the link works once: never send it twice (React strict mode re-runs effects)
    started.current = true;
    api('/auth/verify-email', { method: 'POST', anonymous: true, body: { token } })
      .then(() => setState({ kind: 'done' }))
      .catch((e: unknown) => setState({ kind: 'failed', message: e instanceof ApiError ? e.message : 'We could not confirm your email. Try again later.' }));
  }, [token]);

  return (
    <div className="auth-page single">
      <section className="auth-form">
        <div role="region" aria-label="Email confirmation" style={{ width: '100%', maxWidth: 400 }}>
          <Brand />
          {state.kind === 'working' && <p role="status">Confirming your email…</p>}
          {state.kind === 'done' && (
            <>
              <h2>Email confirmed</h2>
              <p>We will now send you updates about payments and requests on your account.</p>
            </>
          )}
          {state.kind === 'failed' && (
            <>
              <h2>We could not confirm this email</h2>
              <p role="alert">{state.message}</p>
              <p className="muted">Sign in and use “Send a new link” on the reminder at the top of your account.</p>
            </>
          )}
          <p className="alt"><Link to="/">Go to your account</Link></p>
        </div>
      </section>
    </div>
  );
}
