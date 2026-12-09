import { getSession, sessionFrom, setSession, hasSessionHint, type TokenResponse } from '../auth/session';

export class ApiError extends Error {
  constructor(public status: number, public code: string, message: string) {
    super(message);
  }
}

async function toError(res: Response): Promise<ApiError> {
  let code = 'ERROR';
  let message = `Request failed (${res.status})`;
  try {
    const body = await res.json();
    code = body.errorCode ?? body.error ?? code;
    message = body.message ?? message;
  } catch {
    /* non-JSON error body */
  }
  return new ApiError(res.status, code, message);
}

/** Sent with cookie-authenticated calls; a cross-site request cannot add a custom header. */
export const CSRF_HEADER = { 'X-Requested-With': 'securepay-web' };

let refreshing: Promise<boolean> | null = null;

/**
 * Refresh tokens are single use, so concurrent 401s must share ONE refresh call; a second parallel call would
 * present an already-used token and be treated as theft by the server.
 */
export function refreshSession(): Promise<boolean> {
  if (!refreshing) {
    refreshing = (async () => {
      if (!getSession() && !hasSessionHint()) return false;
      try {
        const res = await fetch('/api/auth/refresh', {
          method: 'POST',
          headers: CSRF_HEADER, // the refresh token itself travels in an HttpOnly cookie
        });
        if (!res.ok) {
          // Only a definite rejection ends the session; a network blip must not log people out.
          if (res.status === 401 || res.status === 400) setSession(null);
          return false;
        }
        setSession(sessionFrom((await res.json()) as TokenResponse));
        return true;
      } catch {
        return false;
      }
    })().finally(() => {
      refreshing = null;
    });
  }
  return refreshing;
}

export interface RequestOptions {
  method?: string;
  body?: unknown;
  headers?: Record<string, string>;
  anonymous?: boolean;
}

export async function api<T = unknown>(path: string, opts: RequestOptions = {}): Promise<T> {
  const send = () => {
    const headers: Record<string, string> = { Accept: 'application/json', ...opts.headers };
    if (opts.body !== undefined) headers['Content-Type'] = 'application/json';
    const s = getSession();
    if (!opts.anonymous && s) headers.Authorization = `Bearer ${s.accessToken}`;
    return fetch(`/api${path}`, {
      method: opts.method ?? 'GET',
      headers,
      body: opts.body !== undefined ? JSON.stringify(opts.body) : undefined,
    });
  };

  let res = await send();
  if (res.status === 401 && !opts.anonymous && (await refreshSession())) {
    res = await send();
  }
  if (!res.ok) throw await toError(res);
  if (res.status === 204) return undefined as T;
  const text = await res.text();
  if (!text) return undefined as T;
  try {
    return JSON.parse(text) as T;
  } catch {
    return text as unknown as T;
  }
}
