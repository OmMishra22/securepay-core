import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AuthProvider } from '../auth/AuthContext';
import { setSession } from '../auth/session';
import { WorkBell } from '../components/WorkBell';

const json = (status: number, body: unknown) => new Response(JSON.stringify(body), { status });
const signIn = (username: string, permissions: string[]) =>
  setSession({ accessToken: 'a', claims: { sub: '9', username, roles: ['OPERATOR'], permissions, customerId: null, mustChangePassword: false, exp: 0 } });
const mount = () => render(<MemoryRouter><AuthProvider><WorkBell /></AuthProvider></MemoryRouter>);
let fetchMock: ReturnType<typeof vi.fn>;
beforeEach(() => { fetchMock = vi.fn(); vi.stubGlobal('fetch', fetchMock); });

const funding = (id: number, maker: string) => ({ id, customerId: 5, customerName: 'Asha', amount: 250, maker });

describe('WorkBell', () => {
  it('shows nothing and calls nothing for someone who cannot approve anything', () => {
    signIn('clerk', ['PAYMENT_READ_ANY']);
    const { container } = mount();
    expect(container.querySelector('.workbell')).toBeNull();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('counts only what someone else filed, and each row opens that request', async () => {
    signIn('meera', ['FUNDING_APPROVE']);
    fetchMock.mockImplementation(async (url: string) => {
      if (url.includes('status=PENDING')) return json(200, [funding(1, 'meera'), funding(2, 'ravi'), funding(3, 'ravi')]);
      return json(200, []);
    });
    mount();
    const bell = await screen.findByRole('button', { name: 'Work waiting for you: 2' });
    fireEvent.click(bell);
    const links = (await screen.findAllByRole('link')).map((a) => a.getAttribute('href'));
    expect(links).toEqual(['/ops/funding?open=2&status=PENDING', '/ops/funding?open=3&status=PENDING']);
  });

  it('keeps working when one list fails', async () => {
    signIn('meera', ['FUNDING_APPROVE', 'CONFIG_APPROVE']);
    fetchMock.mockImplementation(async (url: string) => {
      if (url.startsWith('/api/config')) return json(500, { message: 'down' });
      if (url.includes('status=PENDING')) return json(200, [funding(2, 'ravi')]);
      return json(200, []);
    });
    mount();
    await waitFor(() => expect(screen.getByRole('button', { name: 'Work waiting for you: 1' })).toBeTruthy());
  });
});
