import { render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AuthProvider } from '../auth/AuthContext';
import { setSession } from '../auth/session';
import { NotificationBell } from '../components/NotificationBell';

const json = (status: number, body: unknown) => new Response(JSON.stringify(body), { status });
const signIn = (permissions: string[], customerId: number | null = 5) =>
  setSession({ accessToken: 'a', claims: { sub: '1', username: 'asha', roles: ['CUSTOMER'], permissions, customerId, mustChangePassword: false, exp: 0 } });
const mount = () => render(<MemoryRouter><AuthProvider><NotificationBell /></AuthProvider></MemoryRouter>);
let fetchMock: ReturnType<typeof vi.fn>;
beforeEach(() => { fetchMock = vi.fn(); vi.stubGlobal('fetch', fetchMock); });

describe('NotificationBell', () => {
  it('shows the unread count and says so to screen readers', async () => {
    signIn(['NOTIFICATION_READ_OWN']);
    fetchMock.mockResolvedValue(json(200, { count: 3 }));
    mount();
    expect(await screen.findByLabelText('Notifications, 3 unread')).toBeTruthy();
    expect(fetchMock.mock.calls[0][0]).toBe('/api/notifications/5/unread-count');
  });

  it('shows no badge when everything is read', async () => {
    signIn(['NOTIFICATION_READ_OWN']);
    fetchMock.mockResolvedValue(json(200, { count: 0 }));
    mount();
    expect(await screen.findByLabelText('Notifications, none unread')).toBeTruthy();
  });

  it('is absent, and calls nothing, for people without an inbox', () => {
    signIn(['PAYMENT_READ_ANY'], null);
    const { container } = mount();
    expect(container.querySelector('.bell')).toBeNull();
    expect(fetchMock).not.toHaveBeenCalled();
  });
});
