import { useRef, useState, type FormEvent } from 'react';
import { api, ApiError } from '../api/client';
import { useAuth } from '../auth/AuthContext';
import { Field, FormError } from '../components/Field';
import { formatMoney } from '../components/Money';
import { newIdempotencyKey, parseAmount } from '../lib/amount';

interface Reply { depositAmount: number; newBalance: number | null; message: string }

export function Deposit() {
  const { claims } = useAuth();
  const me = claims?.customerId ?? 0;
  const [amountText, setAmountText] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [done, setDone] = useState<Reply | null>(null);
  const key = useRef<{ value: string; amount: number } | null>(null);

  async function submit(e: FormEvent) {
    e.preventDefault();
    setError(null);
    const amount = parseAmount(amountText);
    if (amount === null) return setError('Enter an amount between 0.01 and 999,999.99, with at most two decimals.');
    if (!key.current || key.current.amount !== amount) key.current = { value: newIdempotencyKey(), amount };
    setBusy(true);
    try {
      const reply = await api<Reply>(`/users/${me}/deposit`, {
        method: 'POST',
        headers: { 'Idempotency-Key': key.current.value },
        body: { amount, description: 'Funds added from the web app' },
      });
      key.current = null;
      setDone(reply);
      setAmountText('');
    } catch (err) {
      if (err instanceof ApiError && err.status >= 400 && err.status < 500) key.current = null;
      setError(err instanceof ApiError ? err.message : 'We could not confirm the deposit. Check your balance before trying again.');
    } finally {
      setBusy(false);
    }
  }

  return (
    <>
      <header className="page-head"><h1>Add funds</h1></header>
      <p className="notice">This is a sandbox: funds added here are simulated and no real money moves. They are booked in the ledger like any other entry.</p>
      {done && (
        <p className="notice ok" role="status">
          {formatMoney(done.depositAmount)} added.{done.newBalance !== null && <> Your balance is now {formatMoney(done.newBalance)}.</>}
        </p>
      )}
      <form className="panel narrow" onSubmit={submit} noValidate>
        <Field label="Amount (INR)" inputMode="decimal" autoComplete="off" value={amountText} onChange={(e) => setAmountText(e.target.value)} required />
        <FormError message={error} />
        <button className="primary" disabled={busy || !amountText}>{busy ? 'Adding…' : 'Add funds'}</button>
      </form>
    </>
  );
}
