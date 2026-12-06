import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from '../App';
import { AuthProvider } from '../auth/AuthContext';
import { setSession } from '../auth/session';
import { Approvals } from '../pages/Approvals';
import { Payments } from '../pages/Payments';
import { Reconciliation } from '../pages/Reconciliation';

const json = (status: number, body: unknown) => new Response(JSON.stringify(body), { status });
const signIn = (username: string, permissions: string[]) =>
  setSession({ accessToken: 'a', refreshToken: 'r', claims: { sub: '1', username, roles: ['STAFF'], permissions, customerId: null, mustChangePassword: false, exp: 0 } });
const mount = (ui: React.ReactNode) => render(<MemoryRouter><AuthProvider>{ui}</AuthProvider></MemoryRouter>);

const payment = { id: 7, fromUserId: 1, toUserId: 2, amount: 50, state: 'COMPLETED', correlationId: 'k', failureReason: null, compensationReason: null, attemptCount: 1, nextAttemptAt: null, lastError: null, createdAt: '2026-01-01T00:00:00Z', updatedAt: '2026-01-01T00:00:00Z' };
const pending = { id: 3, requestType: 'REVERSAL', transactionId: 7, reason: 'duplicate', status: 'PENDING', maker: 'maya', checker: null, decisionNote: null, createdAt: '2026-01-01T00:00:00Z', decidedAt: null, expiresAt: null };

let fetchMock: ReturnType<typeof vi.fn>;
beforeEach(() => { fetchMock = vi.fn(); vi.stubGlobal('fetch', fetchMock); });

describe('navigation follows permissions', () => {
  it.each([
    [['RECONCILIATION_READ', 'AUDIT_READ', 'PAYMENT_READ_ANY'], ['Payments', 'Reconciliation', 'Audit log'], ['Approvals', 'Users']],
    [['PAYMENT_REVERSE_APPROVE'], ['Approvals'], ['Payments', 'Reconciliation', 'Users']],
  ])('shows only what %j allows', (perms, shown, hidden) => {
    fetchMock.mockImplementation(async () => json(200, {}));
    signIn('staff', perms);
    render(<MemoryRouter><AuthProvider><AppRoutes /></AuthProvider></MemoryRouter>);
    for (const l of shown) expect(screen.getByRole('link', { name: l })).toBeTruthy();
    for (const l of hidden) expect(screen.queryByRole('link', { name: l })).toBeNull();
  });
});

describe('Payments', () => {
  it('makes no call without permission', () => {
    signIn('x', ['ACCOUNT_READ_OWN']);
    mount(<Payments />);
    expect(screen.getByText(/does not include access/)).toBeTruthy();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('files a reversal request (not a reversal) for a completed payment', async () => {
    signIn('maya', ['PAYMENT_READ_ANY', 'PAYMENT_REVERSE_REQUEST']);
    fetchMock.mockImplementation(async (url: string, init?: RequestInit) =>
      init?.method === 'POST' ? json(202, { id: 3 }) : String(url).endsWith('/events') ? json(200, []) : json(200, payment));
    mount(<Payments />);
    fireEvent.change(screen.getByLabelText('Payment reference'), { target: { value: '7' } });
    fireEvent.click(screen.getByRole('button', { name: 'Look up' }));
    await screen.findByText(/Payment 7/);
    fireEvent.change(screen.getByLabelText('Request a reversal'), { target: { value: 'duplicate' } });
    fireEvent.click(screen.getByRole('button', { name: 'Submit reversal request' }));
    expect(await screen.findByText(/Reversal request 3 filed/)).toBeTruthy();
    const post = fetchMock.mock.calls.find(([, i]) => i?.method === 'POST')!;
    expect(post[0]).toBe('/api/payments/7/reverse');
  });
});

describe('Approvals', () => {
  it('does not let the maker decide their own request', async () => {
    signIn('maya', ['PAYMENT_REVERSE_REQUEST', 'PAYMENT_REVERSE_APPROVE']);
    fetchMock.mockResolvedValue(json(200, [pending]));
    mount(<Approvals />);
    expect(await screen.findByText(/another approver must decide/)).toBeTruthy();
    expect(screen.queryByRole('button', { name: 'Review' })).toBeNull();
  });

  it('requires a note to reject and sends the decision', async () => {
    signIn('fatima', ['PAYMENT_REVERSE_APPROVE']);
    fetchMock.mockImplementation(async (_u: string, init?: RequestInit) => (init?.method === 'POST' ? json(200, {}) : json(200, [pending])));
    mount(<Approvals />);
    fireEvent.click(await screen.findByRole('button', { name: 'Review' }));
    const reject = screen.getByRole('button', { name: 'Reject' }) as HTMLButtonElement;
    expect(reject.disabled).toBe(true);
    fireEvent.change(screen.getByLabelText(/Note/), { target: { value: 'not a duplicate' } });
    expect(reject.disabled).toBe(false);
    fireEvent.click(reject);
    await waitFor(() => expect(fetchMock.mock.calls.some(([u]) => u === '/api/payments/approvals/3/reject')).toBe(true));
  });
});

describe('Reconciliation', () => {
  it('hides the run button from read-only roles and shows findings honestly', async () => {
    signIn('audrey', ['RECONCILIATION_READ']);
    fetchMock.mockImplementation(async () => json(200, [{ id: 1, startedAt: '2026-01-01T00:00:00Z', finishedAt: null, triggeredBy: 'x', status: 'INCOMPLETE', findingCount: 0, findings: [], paymentsChecked: 4, unverified: 1 }]));
    mount(<Reconciliation />);
    await waitFor(() => expect(screen.getAllByText(/Incomplete: could not verify/).length).toBe(2));
    expect(screen.queryByRole('button', { name: 'Run now' })).toBeNull();
  });
});
