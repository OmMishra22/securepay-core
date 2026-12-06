import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AuthProvider } from '../auth/AuthContext';
import { setSession } from '../auth/session';
import { generateTemporaryPassword } from '../lib/password';
import { Audit } from '../pages/Audit';
import { Users } from '../pages/Users';

const json = (status: number, body: unknown) => new Response(JSON.stringify(body), { status });
const signIn = (permissions: string[]) =>
  setSession({ accessToken: 'a', refreshToken: 'r', claims: { sub: '1', username: 'root', roles: ['ADMIN'], permissions, customerId: null, mustChangePassword: false, exp: 0 } });
const mount = (ui: React.ReactNode) => render(<MemoryRouter><AuthProvider>{ui}</AuthProvider></MemoryRouter>);

const users = { content: [
  { id: 1, username: 'root', email: 'r@x.io', status: 'ACTIVE', roles: ['ADMIN'], locked: false, mustChangePassword: false, customerId: null, createdAt: '2026-01-01T00:00:00Z' },
  { id: 2, username: 'omar', email: 'o@x.io', status: 'ACTIVE', roles: ['OPERATOR'], locked: true, mustChangePassword: true, customerId: null, createdAt: '2026-01-01T00:00:00Z' },
], totalPages: 1, number: 0, totalElements: 2 };
const roles = [{ name: 'ADMIN', description: 'a', permissions: [] }, { name: 'OPERATOR', description: 'o', permissions: [] }, { name: 'CUSTOMER', description: 'c', permissions: [] }];

let fetchMock: ReturnType<typeof vi.fn>;
beforeEach(() => {
  fetchMock = vi.fn(async (url: string) => (String(url).includes('/admin/roles') ? json(200, roles) : String(url).includes('/admin/users?') ? json(200, users) : json(200, {})));
  vi.stubGlobal('fetch', fetchMock);
});

describe('temporary passwords', () => {
  it('are long, unambiguous and different each time', () => {
    const a = generateTemporaryPassword(); const b = generateTemporaryPassword();
    expect(a).toHaveLength(16);
    expect(a).not.toBe(b);
    expect(a).toMatch(/^[A-HJ-NP-Za-km-z2-9]+$/);
  });
});

describe('admin pages', () => {
  it('refuse to render for someone without the permission and make no admin API call', () => {
    signIn(['ACCOUNT_READ_OWN']);
    mount(<Users />);
    expect(screen.getByText(/does not include access/)).toBeTruthy();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('lists users with their real state', async () => {
    signIn(['USER_READ']);
    mount(<Users />);
    expect(await screen.findByText('omar')).toBeTruthy();
    expect(screen.getByText('Locked')).toBeTruthy();
    expect(screen.queryByText('Create staff user')).toBeNull(); // no USER_WRITE
  });

  it('cannot deactivate or re-role your own account', async () => {
    signIn(['USER_READ', 'USER_WRITE', 'ROLE_ASSIGN']);
    mount(<Users />);
    fireEvent.click(await screen.findByLabelText('Manage root'));
    expect((screen.getByRole('button', { name: 'Deactivate' }) as HTMLButtonElement).disabled).toBe(true);
    expect((screen.getByRole('button', { name: 'Save roles' }) as HTMLButtonElement).disabled).toBe(true);
  });

  it('creates a staff user and shows the temporary password once', async () => {
    signIn(['USER_READ', 'USER_WRITE', 'ROLE_ASSIGN']);
    fetchMock.mockImplementation(async (url: string, init?: RequestInit) =>
      init?.method === 'POST' ? json(201, { ...users.content[1], id: 3, username: 'nina' })
        : String(url).includes('/admin/roles') ? json(200, roles) : json(200, users));
    mount(<Users />);
    fireEvent.click(await screen.findByText('Create staff user'));
    fireEvent.change(screen.getByLabelText('Username'), { target: { value: 'nina' } });
    fireEvent.change(screen.getByLabelText('Email'), { target: { value: 'n@x.io' } });
    expect(screen.queryByLabelText(/customer/i)).toBeNull(); // CUSTOMER is not offered as a staff role
    fireEvent.click(screen.getByLabelText(/operator/i));
    fireEvent.click(screen.getByRole('button', { name: 'Create user' }));
    expect(await screen.findByText(/Created nina/)).toBeTruthy();
    const post = fetchMock.mock.calls.find(([, i]) => i?.method === 'POST')!;
    expect(JSON.parse(post[1].body)).toMatchObject({ username: 'nina', roles: ['OPERATOR'] });
  });

  it('audit log passes filters to the API', async () => {
    signIn(['AUDIT_READ']);
    fetchMock.mockResolvedValue(json(200, { content: [{ id: 1, actor: 'root', action: 'LOGIN', target: null, outcome: 'SUCCESS', detail: null, ip: '1.2.3.4', createdAt: '2026-01-01T00:00:00Z' }], totalPages: 1, number: 0, totalElements: 1 }));
    mount(<Audit />);
    expect(await screen.findByText('LOGIN')).toBeTruthy();
    fireEvent.change(screen.getByLabelText('Action'), { target: { value: 'LOGIN' } });
    fireEvent.click(screen.getByRole('button', { name: 'Apply' }));
    await waitFor(() => expect(fetchMock.mock.calls.some(([u]) => String(u).includes('action=LOGIN'))).toBe(true));
  });
});
