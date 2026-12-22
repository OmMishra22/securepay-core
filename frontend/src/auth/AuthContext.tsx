import { createContext, useCallback, useContext, useEffect, useMemo, useState, useSyncExternalStore, type ReactNode } from 'react';
import { api, CSRF_HEADER, refreshSession } from '../api/client';
import { getSession, hasPermission, sessionFrom, setSession, hasSessionHint, subscribe, type Claims, type TokenResponse } from './session';

interface AuthValue {
  ready: boolean;
  claims: Claims | null;
  login: (username: string, password: string) => Promise<void>;
  loginWithGoogle: (idToken: string, phone?: string) => Promise<void>;
  logout: () => Promise<void>;
  can: (permission: string) => boolean;
}

const Ctx = createContext<AuthValue | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const session = useSyncExternalStore(subscribe, getSession);
  const [ready, setReady] = useState(() => getSession() !== null || !hasSessionHint());

  useEffect(() => {
    if (ready) return;
    refreshSession().finally(() => setReady(true));
  }, [ready]);

  const login = useCallback(async (username: string, password: string) => {
    const r = await api<TokenResponse>('/auth/login', { method: 'POST', body: { username, password }, anonymous: true });
    setSession(sessionFrom(r));
  }, []);

  const loginWithGoogle = useCallback(async (idToken: string, phone?: string) => {
    const r = await api<TokenResponse>('/auth/google', { method: 'POST', body: { idToken, phone }, anonymous: true });
    setSession(sessionFrom(r));
  }, []);

  const logout = useCallback(async () => {
    const wasSignedIn = getSession() !== null;
    setSession(null);
    if (wasSignedIn) {
      try {
        await api('/auth/logout', { method: 'POST', headers: CSRF_HEADER, anonymous: true });
      } catch {
        /* the token expires on its own; local sign-out already happened */
      }
    }
  }, []);

  const value = useMemo<AuthValue>(
    () => ({
      ready,
      claims: session?.claims ?? null,
      login,
      loginWithGoogle,
      logout,
      can: (p: string) => hasPermission(session?.claims, p),
    }),
    [ready, session, login, loginWithGoogle, logout],
  );
  return <Ctx.Provider value={value}>{children}</Ctx.Provider>;
}

export function useAuth(): AuthValue {
  const v = useContext(Ctx);
  if (!v) throw new Error('useAuth must be used inside AuthProvider');
  return v;
}
