// Session state lives in memory. Only the refresh token is kept in sessionStorage (cleared when the tab closes) so a
// page reload does not sign the person out. Access tokens are never persisted.
export interface Claims {
  sub: string;
  username: string;
  roles: string[];
  permissions: string[];
  customerId: number | null;
  mustChangePassword: boolean;
  exp: number;
}

export interface Session {
  accessToken: string;
  refreshToken: string;
  claims: Claims;
}

export interface TokenResponse {
  accessToken: string;
  refreshToken: string;
  mustChangePassword: boolean;
}

const STORAGE_KEY = 'sp.refresh';

export function decodeClaims(jwt: string): Claims {
  const part = jwt.split('.')[1];
  if (!part) throw new Error('Malformed token');
  const base64 = part.replace(/-/g, '+').replace(/_/g, '/').padEnd(Math.ceil(part.length / 4) * 4, '=');
  const bytes = Uint8Array.from(atob(base64), (c) => c.charCodeAt(0));
  const p = JSON.parse(new TextDecoder().decode(bytes));
  return {
    sub: String(p.sub ?? ''),
    username: String(p.username ?? p.sub ?? ''),
    roles: Array.isArray(p.roles) ? p.roles : [],
    permissions: Array.isArray(p.permissions) ? p.permissions : [],
    customerId: typeof p.cid === 'number' ? p.cid : null,
    mustChangePassword: p.pwd_change_required === true,
    exp: typeof p.exp === 'number' ? p.exp : 0,
  };
}

export function sessionFrom(r: TokenResponse): Session {
  return { accessToken: r.accessToken, refreshToken: r.refreshToken, claims: decodeClaims(r.accessToken) };
}

let current: Session | null = null;
const listeners = new Set<() => void>();

export const getSession = () => current;

export function setSession(s: Session | null) {
  current = s;
  try {
    if (s) sessionStorage.setItem(STORAGE_KEY, s.refreshToken);
    else sessionStorage.removeItem(STORAGE_KEY);
  } catch {
    /* storage unavailable: the session simply will not survive a reload */
  }
  listeners.forEach((l) => l());
}

export function storedRefreshToken(): string | null {
  try {
    return sessionStorage.getItem(STORAGE_KEY);
  } catch {
    return null;
  }
}

export function subscribe(l: () => void) {
  listeners.add(l);
  return () => listeners.delete(l);
}

/** UI convenience only. The backend enforces every permission again on each request. */
export function hasPermission(claims: Claims | null | undefined, permission: string): boolean {
  return !!claims && !claims.mustChangePassword && claims.permissions.includes(permission);
}
