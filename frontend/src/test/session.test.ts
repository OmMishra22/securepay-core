import { describe, expect, it } from 'vitest';
import { decodeClaims, hasPermission } from '../auth/session';

function jwt(payload: object): string {
  const b64 = (o: object) => btoa(String.fromCharCode(...new TextEncoder().encode(JSON.stringify(o)))).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
  return `${b64({ alg: 'RS256' })}.${b64(payload)}.sig`;
}

describe('claims', () => {
  it('reads identity, permissions and customer id from the token', () => {
    const c = decodeClaims(jwt({ sub: '7', username: 'asha', roles: ['CUSTOMER'], permissions: ['ACCOUNT_READ_OWN'], cid: 42, exp: 99 }));
    expect(c).toMatchObject({ sub: '7', username: 'asha', customerId: 42, mustChangePassword: false, exp: 99 });
    expect(hasPermission(c, 'ACCOUNT_READ_OWN')).toBe(true);
    expect(hasPermission(c, 'USER_WRITE')).toBe(false);
  });

  it('treats staff tokens without a customer id as having none', () => {
    expect(decodeClaims(jwt({ sub: '1', roles: ['ADMIN'], permissions: [] })).customerId).toBeNull();
  });

  it('grants nothing while a password change is pending', () => {
    const c = decodeClaims(jwt({ sub: '1', permissions: ['USER_READ'], pwd_change_required: true }));
    expect(c.mustChangePassword).toBe(true);
    expect(hasPermission(c, 'USER_READ')).toBe(false);
  });

  it('copes with non-ASCII names in the payload', () => {
    const c = decodeClaims(jwt({ sub: '1', username: 'zoë' }));
    expect(c.username).toBe('zoë');
  });

  it('rejects a malformed token', () => {
    expect(() => decodeClaims('nonsense')).toThrow();
  });
});
