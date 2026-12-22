import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AuthProvider } from '../auth/AuthContext';
import { setSession } from '../auth/session';
import { Notifications } from '../pages/Notifications';

const json = (status: number, body: unknown) => new Response(JSON.stringify(body), { status });
const signIn = (permissions: string[]) =>
  setSession({ accessToken: 'a', claims: { sub: '1', username: 'asha', roles: ['CUSTOMER'], permissions, customerId: 5, mustChangePassword: false, exp: 0 } });
const mount = () => render(<MemoryRouter><AuthProvider><Notifications /></AuthProvider></MemoryRouter>);
let fetchMock: ReturnType<typeof vi.fn>;
beforeEach(() => { fetchMock = vi.fn(); vi.stubGlobal('fetch', fetchMock); });

describe('Notifications', () => {
  it('makes no call without the permission', () => {
    signIn(['PAYMENT_READ_OWN']);
    mount();
    expect(screen.getByText(/does not include access/)).toBeTruthy();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('lists the signed-in customer\'s own notifications with readable titles', async () => {
    signIn(['NOTIFICATION_READ_OWN']);
    fetchMock.mockResolvedValue(json(200, [
      { id: 2, type: 'SECURITY_PASSWORD_CHANGED', transactionId: null, message: 'Your password was changed.', createdAt: '2026-01-02T00:00:00Z', read: false },
      { id: 1, type: 'FUNDING_CREDITED', transactionId: null, message: '250.00 was added to your account.', createdAt: '2026-01-01T00:00:00Z', read: true },
    ]));
    mount();
    expect(await screen.findByText('Password changed')).toBeTruthy();
    expect(screen.getByText('Money added')).toBeTruthy();
    expect(fetchMock.mock.calls[0][0]).toBe('/api/notifications/5');
  });

  it('shows an empty state', async () => {
    signIn(['NOTIFICATION_READ_OWN']);
    fetchMock.mockResolvedValue(json(200, []));
    mount();
    expect(await screen.findByText(/Nothing yet/)).toBeTruthy();
  });

  it('marks everything read and tells the bell', async () => {
    signIn(['NOTIFICATION_READ_OWN']);
    const heard = vi.fn();
    window.addEventListener('sp:notifications-changed', heard);
    fetchMock.mockImplementation(async (_u: string, i?: RequestInit) =>
      i?.method === 'POST' ? json(200, { marked: 1 }) : json(200, [{ id: 2, type: 'FUNDING_CREDITED', transactionId: null, message: 'x', createdAt: '2026-01-02T00:00:00Z', read: false }]));
    mount();
    await screen.findByText('x');   // the list has loaded, so the button is enabled (it is disabled while nothing is unread)
    fireEvent.click(screen.getByRole('button', { name: 'Mark all as read' }));
    await waitFor(() => expect(fetchMock.mock.calls.some(([, i]) => i?.method === 'POST')).toBe(true), { timeout: 10000 });
    const post = fetchMock.mock.calls.find(([, i]) => i?.method === 'POST');
    expect(post?.[0]).toBe('/api/notifications/5/read-all');
    await waitFor(() => expect(heard).toHaveBeenCalled(), { timeout: 10000 });
    window.removeEventListener('sp:notifications-changed', heard);
  });
});
