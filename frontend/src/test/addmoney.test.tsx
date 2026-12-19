import { fireEvent, render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AuthProvider } from '../auth/AuthContext';
import { setSession } from '../auth/session';
import { AddMoney } from '../pages/AddMoney';

const json = (status: number, body: unknown) => new Response(JSON.stringify(body), { status });
const signIn = (permissions: string[]) =>
  setSession({ accessToken: 'a', claims: { sub: '1', username: 'asha', roles: ['CUSTOMER'], permissions, customerId: 5, mustChangePassword: false, exp: 0 } });
const mount = () => render(<MemoryRouter><AuthProvider><AddMoney /></AuthProvider></MemoryRouter>);
const row = (over: object = {}) => ({ id: 4, amount: 250, reason: 'rent', status: 'PENDING', decisionNote: null, createdAt: '2026-01-01T00:00:00Z', decidedAt: null, postedAt: null, expiresAt: null, ...over });

let fetchMock: ReturnType<typeof vi.fn>;
beforeEach(() => { fetchMock = vi.fn(); vi.stubGlobal('fetch', fetchMock); });
const posts = () => fetchMock.mock.calls.filter(([, i]) => i?.method === 'POST');

describe('AddMoney', () => {
  it('makes no call without the permission', () => {
    signIn(['ACCOUNT_READ_OWN']);
    mount();
    expect(screen.getByText(/does not include access/)).toBeTruthy();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('validates locally, then files a request that carries no customer id', async () => {
    signIn(['FUNDING_REQUEST_OWN']);
    fetchMock.mockImplementation(async (_u: string, i?: RequestInit) => (i?.method === 'POST' ? json(202, row()) : json(200, [])));
    mount();
    fireEvent.change(await screen.findByLabelText(/Amount/), { target: { value: '1.234' } });
    fireEvent.click(screen.getByRole('button', { name: 'Send request' }));
    expect(await screen.findByText(/at most two decimals/)).toBeTruthy();
    expect(posts()).toHaveLength(0);
    fireEvent.change(screen.getByLabelText(/Amount/), { target: { value: '250' } });
    fireEvent.change(screen.getByLabelText(/What is it for/), { target: { value: 'rent' } });
    fireEvent.click(screen.getByRole('button', { name: 'Send request' }));
    expect(await screen.findByText(/Nothing is added to your account until an approver approves it/)).toBeTruthy();
    expect(posts()[0][0]).toBe('/api/users/me/funding-requests');
    expect(JSON.parse(posts()[0][1].body)).toEqual({ amount: 250, reason: 'rent' });
  });

  it('shows the status of earlier requests, including why one was rejected', async () => {
    signIn(['FUNDING_REQUEST_OWN']);
    fetchMock.mockResolvedValue(json(200, [row({ status: 'REJECTED', decisionNote: 'Over your limit' }), row({ id: 3, status: 'POSTED', postedAt: '2026-01-02T00:00:00Z' })]));
    mount();
    expect(await screen.findByText('Rejected')).toBeTruthy();
    expect(screen.getByText(/Over your limit/)).toBeTruthy();
    expect(screen.getByText('Added to your account')).toBeTruthy();
  });
});
