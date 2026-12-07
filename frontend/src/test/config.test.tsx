import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AuthProvider } from '../auth/AuthContext';
import { setSession } from '../auth/session';
import { Configuration } from '../pages/Configuration';

const json = (status: number, body: unknown) => new Response(JSON.stringify(body), { status });
const signIn = (username: string, permissions: string[]) =>
  setSession({ accessToken: 'a', refreshToken: 'r', claims: { sub: '1', username, roles: ['STAFF'], permissions, customerId: null, mustChangePassword: false, exp: 0 } });
const mount = () => render(<MemoryRouter><AuthProvider><Configuration /></AuthProvider></MemoryRouter>);
const prop = { module: 'payment', key: 'payment.max-amount', value: '100000.00', type: 'DECIMAL', description: 'Largest payment', version: 1, updatedBy: 'system', updatedAt: '2026-01-01T00:00:00Z' };
const change = { id: 8, module: 'payment', key: 'payment.max-amount', newValue: '50000', reason: 'risk', status: 'PENDING', maker: 'maya', checker: null, decisionNote: null, createdAt: '2026-01-01T00:00:00Z', expiresAt: null };

let fetchMock: ReturnType<typeof vi.fn>;
const posts = () => fetchMock.mock.calls.filter(([, i]) => i?.method === 'POST');
beforeEach(() => {
  fetchMock = vi.fn(async (u: string, i?: RequestInit) => (i?.method === 'POST' ? json(202, change) : String(u).includes('/changes') ? json(200, [change]) : json(200, [prop])));
  vi.stubGlobal('fetch', fetchMock);
});

describe('Configuration', () => {
  it('makes no call without a config permission', () => {
    signIn('x', ['PAYMENT_READ_ANY']);
    mount();
    expect(screen.getByText(/does not include access/)).toBeTruthy();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('shows parameters and files a change request without applying it', async () => {
    signIn('admin', ['CONFIG_READ', 'CONFIG_REQUEST']);
    mount();
    expect(await screen.findByText('payment.max-amount')).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: 'Propose change' }));
    fireEvent.change(screen.getByLabelText('New value'), { target: { value: '50000' } });
    fireEvent.change(screen.getByLabelText('Reason'), { target: { value: 'risk' } });
    fireEvent.click(screen.getByRole('button', { name: 'File change request' }));
    expect(await screen.findByText(/takes effect only after a different approver/)).toBeTruthy();
    expect(JSON.parse(posts()[0][1].body)).toEqual({ module: 'payment', key: 'payment.max-amount', value: '50000', reason: 'risk' });
    expect(screen.queryByRole('button', { name: 'Approve and apply' })).toBeNull();
  });

  it('blocks the maker from deciding their own change', async () => {
    signIn('maya', ['CONFIG_READ', 'CONFIG_REQUEST', 'CONFIG_APPROVE']);
    mount();
    expect(await screen.findByText(/another approver must decide/)).toBeTruthy();
  });

  it('lets a different approver approve and requires a note to reject', async () => {
    signIn('fatima', ['CONFIG_READ', 'CONFIG_APPROVE']);
    mount();
    fireEvent.click(await screen.findByRole('button', { name: 'Review' }));
    expect((screen.getByRole('button', { name: 'Reject' }) as HTMLButtonElement).disabled).toBe(true);
    fireEvent.click(screen.getByRole('button', { name: 'Approve and apply' }));
    await waitFor(() => expect(posts().some(([u]) => u === '/api/config/changes/8/approve')).toBe(true));
  });
});
