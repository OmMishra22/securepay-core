import { useEffect, useState } from 'react';
import { api, ApiError } from '../api/client';

interface Me { emailVerified?: boolean }

/** Reminds people whose email address is unconfirmed. Email notifications are only sent to confirmed addresses. */
export function VerifyEmailBanner() {
  const [verified, setVerified] = useState<boolean | null>(null);
  const [note, setNote] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    let live = true;
    api<Me>('/auth/me').then((m) => { if (live) setVerified(m.emailVerified ?? true); }).catch(() => { /* the banner is optional */ });
    return () => { live = false; };
  }, []);

  if (verified !== false) return null;

  async function resend() {
    setBusy(true);
    setNote(null);
    try {
      await api('/auth/resend-verification', { method: 'POST' });
      setNote('Link sent. Check your inbox.');
    } catch (e) {
      setNote(e instanceof ApiError ? e.message : 'We could not send the link. Try again later.');
    } finally { setBusy(false); }
  }

  return (
    <div className="notice" role="status">
      <strong>Confirm your email address.</strong> We only send payment and account updates to addresses that are confirmed.{' '}
      <button className="link" onClick={resend} disabled={busy}>Send a new link</button>
      {note && <span> {note}</span>}
    </div>
  );
}
