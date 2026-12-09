import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { api, ApiError } from '../api/client';
import { getSession, setSession, type Session } from '../auth/session';

function jwt(payload: object): string {
  const b64 = (o: object) => btoa(JSON.stringify(o)).replace(/=+$/, '');
  return `${b64({})}.${b64(payload)}.s`;
}
const claims = { sub: '1', username: 'u', roles: [], permissions: [], customerId: 1, mustChangePassword: false, exp: 0 };
const session = (access: string): Session => ({ accessToken: access, claims });
const json = (status: number, body: unknown) => new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });

let fetchMock: ReturnType<typeof vi.fn>;
beforeEach(() => {
  fetchMock = vi.fn();
  vi.stubGlobal('fetch', fetchMock);
  setSession(session('old-access'));
});
afterEach(() => {
  vi.unstubAllGlobals();
  setSession(null);
});

describe('api client', () => {
  it('does not call the server to refresh when there is no session', async () => {
    setSession(null);
    const { refreshSession } = await import('../api/client');
    expect(await refreshSession()).toBe(false);
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('sends the bearer token and returns parsed JSON', async () => {
    fetchMock.mockResolvedValueOnce(json(200, { ok: true }));
    expect(await api('/users/1/balance')).toEqual({ ok: true });
    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/users/1/balance');
    expect(init.headers.Authorization).toBe('Bearer old-access');
  });

  it('refreshes once on 401 and retries with the new token', async () => {
    const fresh = jwt({ sub: '1' });
    fetchMock
      .mockResolvedValueOnce(json(401, { message: 'expired' }))
      .mockResolvedValueOnce(json(200, { accessToken: fresh, mustChangePassword: false }))
      .mockResolvedValueOnce(json(200, { done: 1 }));
    expect(await api('/x')).toEqual({ done: 1 });
    expect(fetchMock.mock.calls[2][1].headers.Authorization).toBe(`Bearer ${fresh}`);
    expect(getSession()?.accessToken).toBe(fresh);
    // The refresh token is an HttpOnly cookie: nothing is sent in the body and a custom header marks the request.
    const [url, init] = fetchMock.mock.calls[1];
    expect(url).toBe('/api/auth/refresh');
    expect(init.body).toBeUndefined();
    expect(init.headers['X-Requested-With']).toBe('securepay-web');
    expect(JSON.stringify(sessionStorage)).not.toMatch(/refresh/i);
  });

  it('shares one refresh between concurrent 401s (refresh tokens are single use)', async () => {
    const fresh = jwt({ sub: '1' });
    fetchMock.mockImplementation(async (url: string, init: RequestInit & { headers: Record<string, string> }) => {
      if (url === '/api/auth/refresh') return json(200, { accessToken: fresh, mustChangePassword: false });
      return init.headers.Authorization === `Bearer ${fresh}` ? json(200, { ok: true }) : json(401, {});
    });
    await Promise.all([api('/a'), api('/b'), api('/c')]);
    expect(fetchMock.mock.calls.filter(([u]) => u === '/api/auth/refresh')).toHaveLength(1);
  });

  it('signs out when the refresh token is rejected', async () => {
    fetchMock.mockResolvedValueOnce(json(401, {})).mockResolvedValueOnce(json(401, { message: 'no' }));
    await expect(api('/x')).rejects.toMatchObject({ status: 401 });
    expect(getSession()).toBeNull();
  });

  it('keeps the session when the refresh attempt fails for network reasons', async () => {
    fetchMock.mockResolvedValueOnce(json(401, {})).mockRejectedValueOnce(new TypeError('offline'));
    await expect(api('/x')).rejects.toBeInstanceOf(ApiError);
    expect(getSession()).not.toBeNull();
  });

  it('turns server error bodies into ApiError with the server message', async () => {
    fetchMock.mockResolvedValueOnce(json(422, { errorCode: 'POLICY_VIOLATION', message: 'Amount above limit' }));
    await expect(api('/x', { method: 'POST', body: {} })).rejects.toMatchObject({ status: 422, code: 'POLICY_VIOLATION', message: 'Amount above limit' });
  });

  it('never attaches or refreshes tokens for anonymous calls', async () => {
    fetchMock.mockResolvedValueOnce(json(401, { message: 'bad credentials' }));
    await expect(api('/auth/login', { method: 'POST', body: {}, anonymous: true })).rejects.toMatchObject({ status: 401 });
    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(fetchMock.mock.calls[0][1].headers.Authorization).toBeUndefined();
  });
});
