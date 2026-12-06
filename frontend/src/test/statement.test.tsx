import { render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AuthProvider } from '../auth/AuthContext';
import { setSession } from '../auth/session';
import { describeLine } from '../lib/statement';
import { Activity } from '../pages/Activity';

const line = (over: object = {}) => ({ entryId: 1, journalId: 1, reference: 'DEPOSIT:FUNDING-9', type: 'DEPOSIT', description: 'Approved funding #9: advance', direction: 'CREDIT', amount: 250, createdAt: '2026-01-01T00:00:00Z', ...over });

describe('describeLine', () => {
  it('labels funding, payments and reversals from the customer’s side', () => {
    expect(describeLine(line() as never)).toEqual({ title: 'Funds added', credit: true });
    expect(describeLine(line({ type: 'TRANSFER', direction: 'DEBIT' }) as never)).toEqual({ title: 'Payment sent', credit: false });
    expect(describeLine(line({ type: 'TRANSFER', direction: 'CREDIT' }) as never)).toEqual({ title: 'Payment received', credit: true });
    expect(describeLine(line({ type: 'REVERSAL', direction: 'DEBIT' }) as never).title).toBe('Reversal debited');
  });
});

describe('Activity statement', () => {
  beforeEach(() => {
    setSession({ accessToken: 'a', refreshToken: 'r', claims: { sub: '1', username: 'asha', roles: ['CUSTOMER'], permissions: ['ACCOUNT_READ_OWN', 'PAYMENT_READ_OWN'], customerId: 5, mustChangePassword: false, exp: 0 } });
  });

  it('shows funds added by staff as a credit, from the ledger', async () => {
    const f = vi.fn(async (_u: string) => new Response(JSON.stringify([line(), line({ entryId: 2, type: 'TRANSFER', direction: 'DEBIT', amount: 40, description: 'Payment 3' })]), { status: 200 }));
    vi.stubGlobal('fetch', f);
    render(<MemoryRouter><AuthProvider><Activity /></AuthProvider></MemoryRouter>);
    expect(await screen.findByText('Funds added')).toBeTruthy();
    expect(screen.getByText('+₹250.00')).toBeTruthy();
    expect(screen.getByText('−₹40.00')).toBeTruthy();
    expect(f.mock.calls[0][0]).toBe('/api/users/5/statement?size=100');
  });
});
