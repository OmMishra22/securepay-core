import { formatMoney } from '../components/Money';

export interface Problem { title: string; body: string; hint: string }

const NOTHING_TAKEN = 'Nothing was taken from your account.';
const limit = (message: string, word: 'maximum' | 'minimum') => {
  const m = new RegExp(`${word} of ([0-9]+(?:\\.[0-9]+)?)`).exec(message);
  return m ? Number(m[1]) : null;
};

/** A plain-language reason for a payment the bank definitely did not make. Never used for unknown outcomes. */
export function explainPaymentProblem(p: { code?: string; status?: number; message?: string }): Problem {
  const message = p.message ?? '';
  switch (p.code) {
    case 'INSUFFICIENT_FUNDS':
      return { title: 'Insufficient balance', body: 'Your account does not have enough money for this payment.', hint: `${NOTHING_TAKEN} Check your balance on Overview, or ask for funds to be added, then try again.` };
    case 'AMOUNT_ABOVE_MAXIMUM': {
      const max = limit(message, 'maximum');
      return { title: 'Amount above the limit', body: max === null ? message : `The most you can send in one payment is ${formatMoney(max)}.`, hint: `${NOTHING_TAKEN} Try a smaller amount.` };
    }
    case 'AMOUNT_BELOW_MINIMUM': {
      const min = limit(message, 'minimum');
      return { title: 'Amount below the minimum', body: min === null ? message : `The smallest payment you can send is ${formatMoney(min)}.`, hint: `${NOTHING_TAKEN} Try a larger amount.` };
    }
    case 'PAYMENTS_DISABLED':
      return { title: 'Payments are paused', body: 'New payments are switched off right now, so this one was not sent.', hint: `${NOTHING_TAKEN} Try again later.` };
    case 'POLICY_UNAVAILABLE':
      return { title: 'Payments are temporarily unavailable', body: 'We could not check the payment rules just now, so this payment was not sent.', hint: `${NOTHING_TAKEN} Try again in a moment.` };
    case 'IDEMPOTENCY_KEY_REUSED':
      return { title: 'This payment could not be sent', body: 'A different payment already used this reference. Start a new payment.', hint: NOTHING_TAKEN };
    default:
  }
  if (p.status === 404) return { title: 'Recipient not found', body: 'No customer has that ID. Check it with the person you are paying.', hint: NOTHING_TAKEN };
  if (p.status === 403) return { title: 'Not allowed', body: 'Your account is not allowed to make this payment.', hint: `${NOTHING_TAKEN} If this is unexpected, contact support.` };
  return { title: 'Payment not completed', body: message || 'The bank did not accept this payment.', hint: NOTHING_TAKEN };
}
