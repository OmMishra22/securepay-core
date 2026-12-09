// Session state lives in memory. The refresh token is an HttpOnly cookie that scripts cannot read; the only thing kept
// in sessionStorage is a harmless "signed in" hint (cleared when the tab closes) so a page reload knows to ask the
// server for a new access token. Access tokens are never persisted.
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
  claims: Claims;
}

export interface TokenResponse {
  accessToken: string;
  mustChangePassword: boolean;
}

const HINT_KEY = 'sp.signedin';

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
  return { accessToken: r.accessToken, claims: decodeClaims(r.accessToken) };
}

let current: Session | null = null;
const listeners = new Set<() => void>();

export const getSession = () => current;

export function setSession(s: Session | null) {
  current = s;
  try {
    if (s) sessionStorage.setItem(HINT_KEY, '1');
    else sessionStorage.removeItem(HINT_KEY);
  } catch {
    /* storage unavailable: the session simply will not survive a reload */
  }
  listeners.forEach((l) => l());
}

export function hasSessionHint(): boolean {
  try {
    return sessionStorage.getItem(HINT_KEY) === '1';
  } catch {
    return false;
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
