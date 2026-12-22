import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AuthProvider } from '../auth/AuthContext';
import { GoogleSignIn } from '../components/GoogleSignIn';

const json = (status: number, body: unknown) => new Response(JSON.stringify(body), { status });
const mount = () => render(<MemoryRouter><AuthProvider><GoogleSignIn /></AuthProvider></MemoryRouter>);
let fetchMock: ReturnType<typeof vi.fn>;
let credential: ((r: { credential: string }) => void) | undefined;

beforeEach(() => {
  fetchMock = vi.fn();
  vi.stubGlobal('fetch', fetchMock);
  credential = undefined;
  (window as unknown as { google: unknown }).google = {
    accounts: { id: { initialize: (c: { callback: typeof credential }) => { credential = c.callback; }, renderButton: vi.fn() } },
  };
});

describe('GoogleSignIn', () => {
  it('stays hidden when the server has Google sign-in switched off', async () => {
    fetchMock.mockResolvedValue(json(200, { enabled: false, clientId: '' }));
    const { container } = mount();
    await waitFor(() => expect(fetchMock).toHaveBeenCalled());
    expect((container.querySelector('.google-signin') as HTMLElement).hidden).toBe(true);
    expect(credential).toBeUndefined();
  });

  it('asks for a phone number when the account is new, then finishes with the same Google token', async () => {
    fetchMock.mockImplementation(async (url: string, init?: RequestInit) => {
      if (url === '/api/auth/google/config') return json(200, { enabled: true, clientId: 'cid' });
      const body = JSON.parse(String(init?.body ?? '{}'));
      if (!body.phone) return json(400, { errorCode: 'PHONE_REQUIRED', message: 'Add a phone number' });
      return json(200, { accessToken: 'h.' + btoa(JSON.stringify({ sub: '1', username: 'asha', roles: [], permissions: [], cid: 5 })) + '.s', mustChangePassword: false });
    });
    mount();
    await waitFor(() => expect(credential).toBeDefined());
    credential!({ credential: 'google-token' });
    const phone = await screen.findByLabelText('Phone number');
    fireEvent.change(phone, { target: { value: '98765 43210' } });
    fireEvent.click(screen.getByRole('button', { name: 'Create my account' }));
    await waitFor(() => {
      const posts = fetchMock.mock.calls.filter(([u]) => u === '/api/auth/google');
      expect(posts).toHaveLength(2);
      expect(JSON.parse(String(posts[1][1].body))).toEqual({ idToken: 'google-token', phone: '98765 43210' });
    });
  });
});
