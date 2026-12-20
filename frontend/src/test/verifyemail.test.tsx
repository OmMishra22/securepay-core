import { render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { VerifyEmail } from '../pages/VerifyEmail';
import { VerifyEmailBanner } from '../components/VerifyEmailBanner';
import { AuthProvider } from '../auth/AuthContext';
import { setSession } from '../auth/session';

const json = (status: number, body?: unknown) => new Response(body === undefined ? null : JSON.stringify(body), { status });
let fetchMock: ReturnType<typeof vi.fn>;
beforeEach(() => { fetchMock = vi.fn(); vi.stubGlobal('fetch', fetchMock); });

describe('VerifyEmail page', () => {
  it('redeems the link once and confirms', async () => {
    fetchMock.mockResolvedValue(json(204));
    render(<MemoryRouter initialEntries={['/verify-email?token=abc']}><VerifyEmail /></MemoryRouter>);
    expect(await screen.findByText('Email confirmed')).toBeTruthy();
    const posts = fetchMock.mock.calls.filter(([, i]) => i?.method === 'POST');
    expect(posts).toHaveLength(1);
    expect(posts[0][0]).toBe('/api/auth/verify-email');
    expect(JSON.parse(posts[0][1].body)).toEqual({ token: 'abc' });
  });

  it('shows the server reason for a bad link and makes no call without a token', async () => {
    fetchMock.mockResolvedValue(json(400, { code: 'INVALID_VERIFICATION_LINK', message: 'This link is invalid or has expired.' }));
    const { unmount } = render(<MemoryRouter initialEntries={['/verify-email?token=bad']}><VerifyEmail /></MemoryRouter>);
    expect(await screen.findByText(/invalid or has expired/)).toBeTruthy();
    unmount();
    fetchMock.mockClear();
    render(<MemoryRouter initialEntries={['/verify-email']}><VerifyEmail /></MemoryRouter>);
    expect(screen.getByText(/incomplete/)).toBeTruthy();
    expect(fetchMock).not.toHaveBeenCalled();
  });
});

describe('VerifyEmailBanner', () => {
  beforeEach(() => setSession({ accessToken: 'a', claims: { sub: '1', username: 'asha', roles: ['CUSTOMER'], permissions: [], customerId: 5, mustChangePassword: false, exp: 0 } }));
  const mount = () => render(<MemoryRouter><AuthProvider><VerifyEmailBanner /></AuthProvider></MemoryRouter>);

  it('shows for an unconfirmed address and can ask for a new link', async () => {
    fetchMock.mockImplementation(async (_u: string, i?: RequestInit) => (i?.method === 'POST' ? json(202) : json(200, { emailVerified: false })));
    mount();
    const button = await screen.findByRole('button', { name: 'Send a new link' });
    button.click();
    await waitFor(() => expect(screen.getByText(/Link sent/)).toBeTruthy());
  });

  it('stays out of the way once confirmed', async () => {
    fetchMock.mockResolvedValue(json(200, { emailVerified: true }));
    mount();
    await waitFor(() => expect(fetchMock).toHaveBeenCalled());
    expect(screen.queryByText(/Confirm your email/)).toBeNull();
  });
});
