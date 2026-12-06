import { render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from '../App';
import { AuthProvider } from '../auth/AuthContext';
import { setSession, type Claims } from '../auth/session';

const base: Claims = { sub: '1', username: 'asha', roles: ['CUSTOMER'], permissions: ['ACCOUNT_READ_OWN'], customerId: 5, mustChangePassword: false, exp: 0 };
const signIn = (c: Partial<Claims>) => setSession({ accessToken: 'a', refreshToken: 'r', claims: { ...base, ...c } });
const at = (path: string) =>
  render(
    <MemoryRouter initialEntries={[path]}>
      <AuthProvider>
        <AppRoutes />
      </AuthProvider>
    </MemoryRouter>,
  );

beforeEach(() => {
  setSession(null);
  vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify({ balance: 1500, name: 'Asha', message: 'x' }), { status: 200 })));
});

describe('route protection', () => {
  it('sends signed-out visitors to the sign-in page', () => {
    at('/');
    expect(screen.getByRole('heading', { name: 'Sign in' })).toBeTruthy();
  });

  it('confines an account with a pending password change to the security page', () => {
    signIn({ mustChangePassword: true, permissions: [] });
    at('/');
    expect(screen.getByRole('heading', { name: 'Change password' })).toBeTruthy();
    expect(screen.queryByRole('link', { name: 'Overview' })).not.toBeNull(); // nav renders, but the page is the security form
  });

  it('shows a customer their balance from the API', async () => {
    signIn({});
    at('/');
    expect(await screen.findByText(/1,500\.00/)).toBeTruthy();
  });

  it('shows staff the role summary, not a customer balance', () => {
    signIn({ roles: ['ADMIN'], permissions: ['USER_READ'], customerId: null, username: 'root' });
    at('/');
    expect(screen.getByText(/Signed in as root/)).toBeTruthy();
    expect(screen.queryByText(/Balance carried forward/)).toBeNull();
  });
});
