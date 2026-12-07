import { useRef, useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { api, ApiError } from '../api/client';
import { useAuth } from '../auth/AuthContext';
import { Dialog } from '../components/Dialog';
import { Field, FormError } from '../components/Field';
import { formatMoney } from '../components/Money';
import { newIdempotencyKey, parseAmount } from '../lib/amount';
import { explainPaymentProblem, type Problem } from '../lib/paymentProblems';
import { describeStatus } from '../lib/status';
import { rupeesInWords } from '../lib/words';

interface Payee { id: number; displayName: string }
interface Reply { transactionId: number; status: string; message: string; failureCode?: string; fromUserBalance: number | null }

type Step =
  | { name: 'form' }
  | { name: 'review'; payee: Payee; amount: number }
  | { name: 'sending'; payee: Payee; amount: number }
  | { name: 'done'; reply: Reply; payee: Payee; amount: number }
  | { name: 'unconfirmed'; payee: Payee; amount: number; reason: string };

export function Send() {
  const { claims } = useAuth();
  const me = claims?.customerId ?? 0;
  const [recipient, setRecipient] = useState('');
  const [amountText, setAmountText] = useState('');
  const [step, setStep] = useState<Step>({ name: 'form' });
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [problem, setProblem] = useState<Problem | null>(null);
  // One logical payment = one key. It is reused for retries of the same payment and renewed for a new one.
  const key = useRef<{ value: string; fingerprint: string } | null>(null);

  async function check(e: FormEvent) {
    e.preventDefault();
    setError(null);
    const id = Number(recipient);
    const amount = parseAmount(amountText);
    if (!Number.isInteger(id) || id <= 0) return setError('Enter the recipient’s customer ID, using digits only.');
    if (id === me) return setError('You can’t send money to yourself.');
    if (amount === null) return setError('Enter an amount between 0.01 and 999,999.99, with at most two decimals.');
    setBusy(true);
    try {
      const payee = await api<Payee>(`/users/${id}/payee`);
      setStep({ name: 'review', payee, amount });
    } catch (err) {
      setError(err instanceof ApiError && err.status === 404 ? 'No customer has that ID. Check it with the person you are paying.' : 'We could not check the recipient. Try again in a moment.');
    } finally {
      setBusy(false);
    }
  }

  async function submit(payee: Payee, amount: number) {
    setError(null);
    setBusy(true);
    const fingerprint = `${payee.id}|${amount}`;
    if (!key.current || key.current.fingerprint !== fingerprint) key.current = { value: newIdempotencyKey(), fingerprint };
    setStep({ name: 'sending', payee, amount });
    try {
      const reply = await api<Reply>(`/users/${me}/payments`, {
        method: 'POST',
        headers: { 'Idempotency-Key': key.current.value },
        body: { toUserId: payee.id, amount },
      });
      if (describeStatus(reply.status).settled) key.current = null;
      if (reply.status === 'COMPLETED' || reply.status === 'FAILED' || reply.status === 'REVERSED') {
        if (reply.status === 'FAILED') setProblem(explainPaymentProblem({ code: reply.failureCode, message: reply.message }));
        setStep({ name: 'done', reply, payee, amount });
      } else {
        setStep({ name: 'unconfirmed', payee, amount, reason: reply.message });
      }
    } catch (err) {
      if (err instanceof ApiError && err.status >= 400 && err.status < 500 && err.status !== 408 && err.status !== 429) {
        // A definite refusal: nothing was sent, so the next attempt is a new payment.
        key.current = null;
        setProblem(explainPaymentProblem({ code: err.code, status: err.status, message: err.message }));
        setStep({ name: 'review', payee, amount });
      } else {
        // Timeout, network loss or a server error: the outcome is unknown, never assume it failed.
        setStep({ name: 'unconfirmed', payee, amount, reason: 'We did not get a final answer from the bank.' });
      }
    } finally {
      setBusy(false);
    }
  }

  function reset() {
    key.current = null;
    setRecipient('');
    setAmountText('');
    setError(null);
    setStep({ name: 'form' });
  }

  return (
    <>
      <header className="page-head"><h1>Send money</h1></header>
      {problem && (
        <Dialog title={problem.title} onClose={() => setProblem(null)}>
          <p>{problem.body}</p>
          <p className="muted">{problem.hint}</p>
        </Dialog>
      )}

      {step.name === 'form' && (
        <form className="panel narrow" onSubmit={check} noValidate>
          <Field label="Recipient’s customer ID" inputMode="numeric" autoComplete="off" hint={`Ask them for it; it is shown on their Overview page. Yours is ${me}.`}
            value={recipient} onChange={(e) => setRecipient(e.target.value)} required />
          <Field label="Amount (INR)" inputMode="decimal" autoComplete="off" value={amountText} onChange={(e) => setAmountText(e.target.value)} required />
          <FormError message={error} />
          <button className="primary" disabled={busy || !recipient || !amountText}>{busy ? 'Checking…' : 'Review payment'}</button>
        </form>
      )}

      {(step.name === 'review' || step.name === 'sending') && (
        <section className="panel narrow" aria-live="polite">
          <h2>Review payment</h2>
          <div className="cheque">
            <p className="pay-to"><small>Pay</small><strong>{step.payee.displayName}</strong><span className="muted">customer {step.payee.id}</span></p>
            <p className="words">{rupeesInWords(step.amount)}</p>
            <p className="figure money">{formatMoney(step.amount)}</p>
          </div>
          <p className="hint">Check the name matches the person you intend to pay. A completed payment can only be undone with an operator’s approval.</p>
          <FormError message={error} />
          <div className="actions">
            <button className="primary" disabled={busy} onClick={() => submit(step.payee, step.amount)}>
              {step.name === 'sending' ? 'Sending…' : `Send ${formatMoney(step.amount)}`}
            </button>
            <button className="secondary" disabled={busy} onClick={() => { setError(null); setStep({ name: 'form' }); }}>Edit</button>
          </div>
        </section>
      )}

      {step.name === 'done' && step.reply.status === 'COMPLETED' && (
        <section className="panel narrow result ok" role="status">
          <h2>Payment sent</h2>
          <p>{formatMoney(step.amount)} went to {step.payee.displayName}. Reference {step.reply.transactionId}.</p>
          {step.reply.fromUserBalance !== null && <p className="muted">Your balance is now {formatMoney(step.reply.fromUserBalance)}.</p>}
          <div className="actions"><button className="primary" onClick={reset}>Send another</button><Link className="secondary button" to="/activity">View activity</Link></div>
        </section>
      )}

      {step.name === 'done' && step.reply.status !== 'COMPLETED' && (
        <section className="panel narrow result bad" role="alert">
          <h2>Payment not completed</h2>
          <p>No money was moved. {step.reply.message}</p>
          <div className="actions"><button className="primary" onClick={reset}>Try again</button></div>
        </section>
      )}

      {step.name === 'unconfirmed' && (
        <section className="panel narrow result wait" role="alert">
          <h2>We’re confirming this payment</h2>
          <p>{step.reason} Your {formatMoney(step.amount)} payment to {step.payee.displayName} may or may not have gone through.</p>
          <p><strong>Don’t send it again.</strong> Check Activity for the final status, or press Check again: it is safe, because it repeats the same payment instead of making a new one.</p>
          <div className="actions">
            <button className="primary" disabled={busy} onClick={() => submit(step.payee, step.amount)}>{busy ? 'Checking…' : 'Check again'}</button>
            <Link className="secondary button" to="/activity">View activity</Link>
          </div>
        </section>
      )}
    </>
  );
}
