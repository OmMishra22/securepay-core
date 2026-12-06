import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AuthProvider } from '../auth/AuthContext';
import { setSession } from '../auth/session';
import { Funding } from '../pages/Funding';

const json = (status: number, body: unknown) => new Response(JSON.stringify(body), { status });
const signIn = (username: string, permissions: string[]) =>
  setSession({ accessToken: 'a', refreshToken: 'r', claims: { sub: '1', username, roles: ['STAFF'], permissions, customerId: null, mustChangePassword: false, exp: 0 } });
const mount = () => render(<MemoryRouter><AuthProvider><Funding /></AuthProvider></MemoryRouter>);
const row = (over: object = {}) => ({ id: 4, customerId: 5, customerName: 'Asha', amount: 250, reason: 'advance', status: 'PENDING', maker: 'maya', checker: null, decisionNote: null, createdAt: '2026-01-01T00:00:00Z', postedAt: null, expiresAt: null, ...over });

let fetchMock: ReturnType<typeof vi.fn>;
beforeEach(() => { fetchMock = vi.fn(); vi.stubGlobal('fetch', fetchMock); });
const posts = () => fetchMock.mock.calls.filter(([, i]) => i?.method === 'POST');

describe('Funding', () => {
  it('makes no call for customers or unrelated staff', () => {
    signIn('x', ['PAYMENT_READ_ANY']);
    mount();
    expect(screen.getByText(/does not include access/)).toBeTruthy();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('validates the request locally, then files it without crediting anything', async () => {
    signIn('maya', ['FUNDING_REQUEST']);
    fetchMock.mockImplementation(async (_u: string, i?: RequestInit) => (i?.method === 'POST' ? json(202, row()) : json(200, [])));
    mount();
    fireEvent.change(await screen.findByLabelText('Customer ID'), { target: { value: '5' } });
    fireEvent.change(screen.getByLabelText(/Amount/), { target: { value: '1.234' } });
    fireEvent.click(screen.getByRole('button', { name: 'File request' }));
    expect(await screen.findByText(/at most two decimals/)).toBeTruthy();
    expect(posts()).toHaveLength(0);
    fireEvent.change(screen.getByLabelText(/Amount/), { target: { value: '250' } });
    fireEvent.change(screen.getByLabelText('Reason'), { target: { value: 'advance' } });
    fireEvent.click(screen.getByRole('button', { name: 'File request' }));
    expect(await screen.findByText(/Nothing is credited until a different approver/)).toBeTruthy();
    expect(posts()[0][0]).toBe('/api/users/funding-requests');
    expect(JSON.parse(posts()[0][1].body)).toEqual({ customerId: 5, amount: 250, reason: 'advance' });
  });

  it('does not let the maker decide their own request', async () => {
    signIn('maya', ['FUNDING_REQUEST', 'FUNDING_APPROVE']);
    fetchMock.mockImplementation(async () => json(200, [row()]));
    mount();
    expect(await screen.findByText(/another approver must decide/)).toBeTruthy();
    expect(screen.queryByRole('button', { name: 'Review' })).toBeNull();
  });

  it('lets a different approver approve, and rejection needs a note', async () => {
    signIn('fatima', ['FUNDING_APPROVE']);
    fetchMock.mockImplementation(async (_u: string, i?: RequestInit) => (i?.method === 'POST' ? json(200, row({ status: 'POSTED' })) : json(200, [row()])));
    mount();
    fireEvent.click(await screen.findByRole('button', { name: 'Review' }));
    expect((screen.getByRole('button', { name: 'Reject' }) as HTMLButtonElement).disabled).toBe(true);
    fireEvent.click(screen.getByRole('button', { name: 'Approve and credit' }));
    await waitFor(() => expect(posts().some(([u]) => u === '/api/users/funding-requests/4/approve')).toBe(true));
    expect(await screen.findByText(/credited to Asha/)).toBeTruthy();
  });

  it('shows an approved-but-unconfirmed credit as retryable, never as done', async () => {
    signIn('fatima', ['FUNDING_APPROVE']);
    fetchMock.mockImplementation(async (_u: string, i?: RequestInit) => (i?.method === 'POST' ? json(200, row({ status: 'POSTED' })) : json(200, [row({ status: 'APPROVED', checker: 'fatima' })])));
    mount();
    expect(await screen.findByText(/credit not confirmed/)).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: 'Confirm credit' }));
    await waitFor(() => expect(posts().some(([u]) => u === '/api/users/funding-requests/4/complete')).toBe(true));
  });
});
