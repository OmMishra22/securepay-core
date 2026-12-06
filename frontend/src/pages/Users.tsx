import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { api, ApiError } from '../api/client';
import { useAuth } from '../auth/AuthContext';
import { Field, FormError } from '../components/Field';
import { Forbidden } from '../components/Forbidden';
import { generateTemporaryPassword } from '../lib/password';

interface User { id: number; username: string; email: string; status: 'ACTIVE' | 'DISABLED'; roles: string[]; locked: boolean; mustChangePassword: boolean; customerId: number | null; createdAt: string }
interface Page<T> { content: T[]; totalPages: number; number: number; totalElements: number }
interface Role { name: string; description: string; permissions: string[] }

const msg = (e: unknown, fallback: string) => (e instanceof ApiError ? e.message : fallback);

function stateOf(u: User): { label: string; tone: string } {
  if (u.status === 'DISABLED') return { label: 'Deactivated', tone: 'bad' };
  if (u.locked) return { label: 'Locked', tone: 'bad' };
  if (u.mustChangePassword) return { label: 'Password change pending', tone: 'wait' };
  return { label: 'Active', tone: 'ok' };
}

function RolePicker({ roles, value, onChange, disabled }: { roles: Role[]; value: string[]; onChange: (v: string[]) => void; disabled?: boolean }) {
  return (
    <fieldset className="roles" disabled={disabled}>
      <legend>Roles</legend>
      {roles.map((r) => (
        <label key={r.name} className="role-option">
          <input type="checkbox" checked={value.includes(r.name)}
            onChange={(e) => onChange(e.target.checked ? [...value, r.name] : value.filter((x) => x !== r.name))} />
          <span><strong>{r.name.toLowerCase().replace('_', ' ')}</strong><small>{r.description}</small></span>
        </label>
      ))}
    </fieldset>
  );
}

function CreateStaff({ roles, canAssign, onDone, onCancel }: { roles: Role[]; canAssign: boolean; onDone: (u: User, password: string) => void; onCancel: () => void }) {
  const [f, setF] = useState({ username: '', email: '', fullName: '', phone: '', password: generateTemporaryPassword() });
  const [picked, setPicked] = useState<string[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const set = (k: keyof typeof f) => (e: React.ChangeEvent<HTMLInputElement>) => setF({ ...f, [k]: e.target.value });

  async function submit(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const user = await api<User>('/admin/users', {
        method: 'POST',
        body: { username: f.username.trim(), email: f.email.trim(), fullName: f.fullName.trim() || undefined, phone: f.phone.trim() || undefined, temporaryPassword: f.password, roles: picked },
      });
      onDone(user, f.password);
    } catch (err) {
      setError(msg(err, 'We could not create the user. Try again in a moment.'));
    } finally {
      setBusy(false);
    }
  }

  return (
    <form className="panel" onSubmit={submit} noValidate aria-label="Create staff user">
      <h2>Create staff user</h2>
      <div className="two-col">
        <Field label="Username" autoComplete="off" value={f.username} onChange={set('username')} required />
        <Field label="Email" type="email" autoComplete="off" value={f.email} onChange={set('email')} required />
        <Field label="Full name" autoComplete="off" value={f.fullName} onChange={set('fullName')} />
        <Field label="Phone" type="tel" autoComplete="off" value={f.phone} onChange={set('phone')} />
      </div>
      <Field label="Temporary password" autoComplete="off" value={f.password} onChange={set('password')} hint="Share it with the person securely. They must replace it at first sign-in." required />
      <button type="button" className="secondary" onClick={() => setF({ ...f, password: generateTemporaryPassword() })}>Generate another</button>
      {canAssign
        ? <RolePicker roles={roles} value={picked} onChange={setPicked} />
        : <p className="hint">You can create the user, but assigning roles needs the role-assignment permission.</p>}
      <FormError message={error} />
      <div className="actions">
        <button className="primary" disabled={busy || !f.username || !f.email || !f.password}>{busy ? 'Creating…' : 'Create user'}</button>
        <button type="button" className="secondary" onClick={onCancel}>Cancel</button>
      </div>
    </form>
  );
}

function Manage({ user, roles, me, canWrite, canAssign, onChanged, onClose }: { user: User; roles: Role[]; me: string; canWrite: boolean; canAssign: boolean; onChanged: (u: User, note: string) => void; onClose: () => void }) {
  const [picked, setPicked] = useState<string[]>(user.roles);
  const [temp, setTemp] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const isMe = String(user.id) === me;

  async function run<T>(fn: () => Promise<T>, done: (r: T) => void) {
    setBusy(true);
    setError(null);
    try { done(await fn()); } catch (e) { setError(msg(e, 'That did not work. Try again in a moment.')); } finally { setBusy(false); }
  }
  const post = (path: string) => run(() => api<User>(`/admin/users/${user.id}/${path}`, { method: 'POST' }), (u) => onChanged(u, `${u.username} updated.`));

  return (
    <section className="panel manage" aria-label={`Manage ${user.username}`}>
      <div className="manage-head">
        <h2>{user.username}</h2>
        <button className="link" onClick={onClose}>Close</button>
      </div>
      <p className="muted">{user.email}{user.customerId ? ` · customer ${user.customerId}` : ''}</p>
      {isMe && <p className="hint">This is your own account, so you can’t deactivate it or change its roles.</p>}

      {canWrite && (
        <div className="actions">
          {user.status === 'ACTIVE'
            ? <button className="secondary danger" disabled={busy || isMe} onClick={() => post('deactivate')}>Deactivate</button>
            : <button className="secondary" disabled={busy} onClick={() => post('activate')}>Reactivate</button>}
          {user.locked && <button className="secondary" disabled={busy} onClick={() => post('unlock')}>Unlock</button>}
        </div>
      )}

      {canAssign && (
        <>
          <RolePicker roles={roles} value={picked} onChange={setPicked} disabled={isMe} />
          <button className="primary" disabled={busy || isMe || picked.length === 0}
            onClick={() => run(() => api<User>(`/admin/users/${user.id}/roles`, { method: 'PUT', body: { roles: picked } }), (u) => onChanged(u, `Roles saved for ${u.username}.`))}>
            Save roles
          </button>
        </>
      )}

      {canWrite && (
        <div className="reset">
          <Field label="Reset password" autoComplete="off" value={temp} onChange={(e) => setTemp(e.target.value)} hint="Sets a temporary password; they must change it at next sign-in." />
          <div className="actions">
            <button className="secondary" onClick={() => setTemp(generateTemporaryPassword())}>Generate</button>
            <button className="primary" disabled={busy || !temp}
              onClick={() => run(() => api<void>(`/admin/users/${user.id}/reset-password`, { method: 'POST', body: { temporaryPassword: temp } }), () => { onChanged(user, `Password reset for ${user.username}. Temporary password: ${temp}`); setTemp(''); })}>
              Reset password
            </button>
          </div>
        </div>
      )}
      <FormError message={error} />
    </section>
  );
}

export function Users() {
  const { can, claims } = useAuth();
  const [data, setData] = useState<Page<User> | null>(null);
  const [roles, setRoles] = useState<Role[]>([]);
  const [page, setPage] = useState(0);
  const [error, setError] = useState<string | null>(null);
  const [creating, setCreating] = useState(false);
  const [selected, setSelected] = useState<User | null>(null);
  const [note, setNote] = useState<string | null>(null);

  const load = useCallback(async () => {
    try {
      setData(await api<Page<User>>(`/admin/users?page=${page}&size=20`));
      setError(null);
    } catch (e) { setError(msg(e, 'Could not load users.')); }
  }, [page]);
  useEffect(() => { if (can('USER_READ')) void load(); }, [load, can]);
  useEffect(() => { if (can('USER_READ')) api<Role[]>('/admin/roles').then(setRoles).catch(() => setRoles([])); }, [can]);

  if (!can('USER_READ')) return <Forbidden />;
  const staffRoles = roles.filter((r) => r.name !== 'CUSTOMER');

  return (
    <>
      <header className="page-head split">
        <h1>Users</h1>
        {can('USER_WRITE') && !creating && <button className="primary" onClick={() => { setCreating(true); setSelected(null); setNote(null); }}>Create staff user</button>}
      </header>
      {note && <p className="notice ok" role="status">{note}</p>}
      {creating && (
        <CreateStaff roles={staffRoles} canAssign={can('ROLE_ASSIGN')} onCancel={() => setCreating(false)}
          onDone={(u, pw) => { setCreating(false); setNote(`Created ${u.username}. Temporary password: ${pw} (shown once; they must change it at first sign-in).`); void load(); }} />
      )}
      {selected && (
        <Manage key={selected.id} user={selected} roles={staffRoles.length ? roles : []} me={claims?.sub ?? ''} canWrite={can('USER_WRITE')} canAssign={can('ROLE_ASSIGN')}
          onClose={() => setSelected(null)} onChanged={(u, n) => { setSelected(u); setNote(n); void load(); }} />
      )}
      {error && <p className="form-error" role="alert">{error}</p>}
      {!data && !error && <p className="muted">Loading…</p>}
      {data && (
        <div className="panel table-wrap">
          <table className="ledger">
            <thead><tr><th>User</th><th>Roles</th><th>Status</th><th><span className="sr">Actions</span></th></tr></thead>
            <tbody>
              {data.content.map((u) => {
                const s = stateOf(u);
                return (
                  <tr key={u.id}>
                    <td><strong>{u.username}</strong><br /><span className="muted">{u.email}</span></td>
                    <td>{u.roles.map((r) => <span key={r} className="badge neutral role-badge">{r.toLowerCase().replace('_', ' ')}</span>)}</td>
                    <td><span className={`badge ${s.tone}`}>{s.label}</span></td>
                    <td className="num"><button className="link" onClick={() => { setSelected(u); setCreating(false); setNote(null); }} aria-label={`Manage ${u.username}`}>Manage</button></td>
                  </tr>
                );
              })}
            </tbody>
          </table>
          <div className="pager">
            <button className="secondary" disabled={page === 0} onClick={() => setPage(page - 1)}>Previous</button>
            <span className="muted">Page {data.number + 1} of {Math.max(data.totalPages, 1)} · {data.totalElements} users</span>
            <button className="secondary" disabled={page + 1 >= data.totalPages} onClick={() => setPage(page + 1)}>Next</button>
          </div>
        </div>
      )}
    </>
  );
}
