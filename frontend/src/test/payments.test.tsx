import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AuthProvider } from '../auth/AuthContext';
import { setSession } from '../auth/session';
import { parseAmount } from '../lib/amount';
import { describeStatus, isInFlight } from '../lib/status';
import { rupeesInWords } from '../lib/words';
import { Send } from '../pages/Send';

const json = (status: number, body: unknown) => new Response(JSON.stringify(body), { status });

describe('parseAmount', () => {
  it.each([['10', 10], ['10.5', 10.5], ['0.01', 0.01], ['999999.99', 999999.99]])('accepts %s', (i, n) => expect(parseAmount(i)).toBe(n));
  it.each(['', '0', '0.00', '-5', '1.234', '1e3', 'abc', '1,000', '1000000', '5.'])('rejects %j', (i) => expect(parseAmount(i)).toBeNull());
});

describe('rupeesInWords', () => {
  it.each([
    [25.5, 'Rupees Twenty-Five and Fifty Paise only'],
    [0.01, 'Rupees Zero and One Paise only'],
    [100000, 'Rupees One Lakh only'],
    [999999.99, 'Rupees Nine Lakh Ninety-Nine Thousand Nine Hundred Ninety-Nine and Ninety-Nine Paise only'],
    [1200, 'Rupees One Thousand Two Hundred only'],
  ])('writes %s as a cheque amount', (n, words) => expect(rupeesInWords(n)).toBe(words));
});

describe('status mapping', () => {
  it('treats in-flight and unknown-outcome states as unsettled', () => {
    for (const s of ['INITIATED', 'POSTING', 'COMPENSATING', 'COMPENSATION_PENDING', 'MANUAL_REVIEW']) expect(isInFlight(s)).toBe(true);
    for (const s of ['COMPLETED', 'FAILED', 'REVERSED']) expect(isInFlight(s)).toBe(false);
    expect(describeStatus('MANUAL_REVIEW').label).toBe('Under review');
  });
});

describe('Send money', () => {
  let fetchMock: ReturnType<typeof vi.fn>;
  beforeEach(() => {
    setSession({ accessToken: 'a', refreshToken: 'r', claims: { sub: '1', username: 'asha', roles: ['CUSTOMER'], permissions: ['PAYMENT_CREATE_OWN'], customerId: 5, mustChangePassword: false, exp: 0 } });
    fetchMock = vi.fn();
    vi.stubGlobal('fetch', fetchMock);
  });

  const open = async () => {
    render(<MemoryRouter><AuthProvider><Send /></AuthProvider></MemoryRouter>);
    fireEvent.change(await screen.findByLabelText(/customer ID/i), { target: { value: '9' } });
    fireEvent.change(screen.getByLabelText(/Amount/i), { target: { value: '25.50' } });
    fireEvent.click(screen.getByRole('button', { name: 'Review payment' }));
    await screen.findByText(/Review payment/, { selector: 'h2' });
  };
  const paymentCalls = () => fetchMock.mock.calls.filter(([u]) => String(u).endsWith('/users/5/payments'));

  it('refuses to pay yourself without calling the API', async () => {
    render(<MemoryRouter><AuthProvider><Send /></AuthProvider></MemoryRouter>);
    fireEvent.change(await screen.findByLabelText(/customer ID/i), { target: { value: '5' } });
    fireEvent.change(screen.getByLabelText(/Amount/i), { target: { value: '10' } });
    fireEvent.click(screen.getByRole('button', { name: 'Review payment' }));
    expect(await screen.findByText(/yourself/)).toBeTruthy();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('confirms the payee, then sends with an Idempotency-Key', async () => {
    fetchMock.mockResolvedValueOnce(json(200, { id: 9, displayName: 'Ra*** K***' }))
      .mockResolvedValueOnce(json(200, { transactionId: 77, status: 'COMPLETED', message: 'ok', fromUserBalance: 100 }));
    await open();
    expect(screen.getByText(/Ra\*\*\* K\*\*\*/)).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: /Send/ }));
    expect(await screen.findByText('Payment sent')).toBeTruthy();
    const [, init] = paymentCalls()[0];
    expect(init.headers['Idempotency-Key']).toMatch(/^web-/);
    expect(JSON.parse(init.body)).toEqual({ toUserId: 9, amount: 25.5 });
  });

  it('on a timeout says the outcome is unknown and retries with the SAME key', async () => {
    fetchMock.mockResolvedValueOnce(json(200, { id: 9, displayName: 'Ra*** K***' }))
      .mockRejectedValueOnce(new TypeError('network'))
      .mockResolvedValueOnce(json(200, { transactionId: 78, status: 'COMPLETED', message: 'ok', fromUserBalance: 1 }));
    await open();
    fireEvent.click(screen.getByRole('button', { name: /Send/ }));
    expect(await screen.findByText(/confirming this payment/)).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: 'Check again' }));
    await waitFor(() => expect(screen.getByText('Payment sent')).toBeTruthy());
    const calls = paymentCalls();
    expect(calls).toHaveLength(2);
    expect(calls[1][1].headers['Idempotency-Key']).toBe(calls[0][1].headers['Idempotency-Key']);
  });

  it('explains an insufficient-balance refusal in a dialog and allows editing', async () => {
    fetchMock.mockResolvedValueOnce(json(200, { id: 9, displayName: 'Ra*** K***' }))
      .mockResolvedValueOnce(json(422, { errorCode: 'INSUFFICIENT_FUNDS', message: 'Insufficient funds' }));
    await open();
    fireEvent.click(screen.getByRole('button', { name: /Send/ }));
    const dialog = await screen.findByRole('alertdialog');
    expect(dialog.textContent).toMatch(/Insufficient balance/);
    expect(dialog.textContent).toMatch(/Nothing was taken/);
    fireEvent.keyDown(document, { key: 'Escape' });
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    expect(screen.getByRole('button', { name: 'Edit' })).toBeTruthy();
  });

  it('names the limit when the amount is above the maximum', async () => {
    fetchMock.mockResolvedValueOnce(json(200, { id: 9, displayName: 'Ra*** K***' }))
      .mockResolvedValueOnce(json(400, { errorCode: 'AMOUNT_ABOVE_MAXIMUM', message: 'Amount exceeds the maximum of 100000.00' }));
    await open();
    fireEvent.click(screen.getByRole('button', { name: /Send/ }));
    const dialog = await screen.findByRole('alertdialog');
    expect(dialog.textContent).toMatch(/Amount above the limit/);
    expect(dialog.textContent).toMatch(/1,00,000\.00/);
  });

  it('explains a payment the ledger rejected (FAILED reply) and says no money moved', async () => {
    fetchMock.mockResolvedValueOnce(json(200, { id: 9, displayName: 'Ra*** K***' }))
      .mockResolvedValueOnce(json(200, { transactionId: 5, status: 'FAILED', failureCode: 'INSUFFICIENT_FUNDS', message: 'Insufficient balance', fromUserBalance: null }));
    await open();
    fireEvent.click(screen.getByRole('button', { name: /Send/ }));
    expect((await screen.findByRole('alertdialog')).textContent).toMatch(/Insufficient balance/);
    expect(screen.getByText(/No money was moved/)).toBeTruthy();
  });

  it('never shows a failure dialog for an unknown outcome', async () => {
    fetchMock.mockResolvedValueOnce(json(200, { id: 9, displayName: 'Ra*** K***' })).mockRejectedValueOnce(new TypeError('network'));
    await open();
    fireEvent.click(screen.getByRole('button', { name: /Send/ }));
    expect(await screen.findByText(/confirming this payment/)).toBeTruthy();
    expect(screen.queryByRole('alertdialog')).toBeNull();
  });
});
