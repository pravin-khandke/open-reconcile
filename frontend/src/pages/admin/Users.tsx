import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { api, ApiError } from '../../api';
import { useAuth } from '../../auth';
import { Alert, Status } from '../../components/Alert';
import { Confirm } from '../../components/Confirm';
import { PASSWORD_HINT, checkPassword } from '../../passwordRules';
import type { UserView } from '../../types';

type Pending = { kind: 'disable' | 'delete' | 'reset'; user: UserView };

const USERNAME = /^[a-z0-9._-]{3,64}$/;

export function Users() {
  const { user: me } = useAuth();
  const [users, setUsers] = useState<UserView[] | null>(null);
  const [message, setMessage] = useState<string | null>(null);
  const [status, setStatus] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [pending, setPending] = useState<Pending | null>(null);

  // create form
  const [username, setUsername] = useState('');
  const [displayName, setDisplayName] = useState('');
  const [role, setRole] = useState<'ADMIN' | 'REVIEWER'>('REVIEWER');
  const [password, setPassword] = useState('');
  const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});

  // reset dialog
  const [newPassword, setNewPassword] = useState('');
  const [resetError, setResetError] = useState<string | null>(null);

  const load = useCallback(async () => {
    try {
      setUsers(await api.users());
    } catch (e) {
      setMessage(e instanceof Error ? e.message : 'could not load users');
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  const run = async (action: () => Promise<unknown>, done: string) => {
    if (busy) return false;
    setBusy(true);
    setMessage(null);
    setStatus(null);
    try {
      await action();
      setStatus(done);
      await load();
      return true;
    } catch (e) {
      if (e instanceof ApiError && e.code === 'HAS_HISTORY') setMessage('This user has history: disable instead of deleting.');
      else setMessage(e instanceof Error ? e.message : 'the request failed');
      return false;
    } finally {
      setBusy(false);
    }
  };

  const create = async (e: FormEvent) => {
    e.preventDefault();
    const errors: Record<string, string> = {};
    if (!USERNAME.test(username)) errors.username = 'Username must be 3 to 64 characters of a-z, 0-9, dot, underscore or hyphen (lowercase).';
    const pw = checkPassword(password, username);
    if (pw) errors.password = pw;
    setFieldErrors(errors);
    if (Object.keys(errors).length > 0) return;
    if (busy) return;
    setBusy(true);
    setMessage(null);
    setStatus(null);
    const body = { username, password, role, ...(displayName.trim() ? { displayName: displayName.trim() } : {}) };
    try {
      await api.createUser(body);
      setStatus(`User ${username} created.`);
      setUsername('');
      setDisplayName('');
      setRole('REVIEWER');
      await load();
    } catch (err) {
      if (err instanceof ApiError && err.errors) setFieldErrors(err.errors);
      setMessage(err instanceof Error ? err.message : 'the request failed');
    } finally {
      setPassword('');
      setBusy(false);
    }
  };

  const closeDialog = () => {
    setPending(null);
    setNewPassword('');
    setResetError(null);
  };

  const confirm = async () => {
    if (!pending) return;
    const { kind, user } = pending;
    if (kind === 'reset') {
      const err = checkPassword(newPassword, user.username);
      setResetError(err);
      if (err) return;
      const pw = newPassword;
      setNewPassword('');
      const ok = await run(() => api.resetPassword(user.id, pw), `Password of ${user.username} was reset.`);
      if (ok) closeDialog();
      return;
    }
    setPending(null);
    if (kind === 'disable') await run(() => api.disableUser(user.id), `${user.username} was disabled.`);
    else await run(() => api.deleteUser(user.id), `${user.username} was deleted.`);
  };

  if (!users) {
    return (
      <main>
        <h1>Users</h1>
        <Alert message={message} />
        {!message && <p className="notice">Loading...</p>}
      </main>
    );
  }

  return (
    <main>
      <h1>Users</h1>
      <Alert message={message} />
      <Status message={status} />
      <table>
        <thead>
          <tr>
            <th scope="col">Username</th>
            <th scope="col">Name</th>
            <th scope="col">Role</th>
            <th scope="col">State</th>
            <th scope="col">Actions</th>
          </tr>
        </thead>
        <tbody>
          {users.map((u) => {
            const self = u.username === me?.username;
            return (
              <tr key={u.id}>
                <td>{u.username}</td>
                <td>{u.displayName ?? ''}</td>
                <td>
                  <select aria-label={`Role of ${u.username}`} value={u.role} disabled={self || busy}
                          onChange={(e) => void run(() => api.updateUser(u.id, { role: e.target.value, enabled: u.enabled, displayName: u.displayName }),
                            `Role of ${u.username} changed.`)}>
                    <option value="REVIEWER">REVIEWER</option>
                    <option value="ADMIN">ADMIN</option>
                  </select>
                </td>
                <td>{u.enabled ? 'enabled' : 'disabled'}</td>
                <td className="row-actions">
                  {u.enabled ? (
                    <button type="button" disabled={self || busy} onClick={() => setPending({ kind: 'disable', user: u })}>Disable</button>
                  ) : (
                    <button type="button" disabled={self || busy}
                            onClick={() => void run(() => api.enableUser(u.id), `${u.username} was enabled.`)}>Enable</button>
                  )}
                  <button type="button" disabled={self || busy} onClick={() => setPending({ kind: 'reset', user: u })}>Reset password</button>
                  <button type="button" className="danger" disabled={self || busy} onClick={() => setPending({ kind: 'delete', user: u })}>Delete</button>
                  {self && <span className="muted"> This is you. Ask another admin to change your account.</span>}
                </td>
              </tr>
            );
          })}
        </tbody>
      </table>

      <form onSubmit={(e) => void create(e)} noValidate autoComplete="off">
        <fieldset>
          <legend>Create user</legend>
          <div className="fields">
            <div className="field">
              <label htmlFor="new-username">Username</label>
              <input id="new-username" value={username} onChange={(e) => setUsername(e.target.value)} autoCapitalize="none" spellCheck={false}
                     aria-invalid={fieldErrors.username ? true : undefined} aria-describedby="new-username-hint" />
              <span id="new-username-hint" className="help">Lowercase letters, digits, dot, underscore or hyphen, 3 to 64 characters.</span>
              {fieldErrors.username && <span className="field-error">{fieldErrors.username}</span>}
            </div>
            <div className="field">
              <label htmlFor="new-display">Display name (optional)</label>
              <input id="new-display" value={displayName} onChange={(e) => setDisplayName(e.target.value)} />
            </div>
            <div className="field">
              <label htmlFor="new-role">Role</label>
              <select id="new-role" value={role} onChange={(e) => setRole(e.target.value as 'ADMIN' | 'REVIEWER')}>
                <option value="REVIEWER">REVIEWER</option>
                <option value="ADMIN">ADMIN</option>
              </select>
            </div>
            <div className="field">
              <label htmlFor="new-password">Password</label>
              <input id="new-password" type="password" value={password} onChange={(e) => setPassword(e.target.value)} autoComplete="new-password"
                     aria-invalid={fieldErrors.password ? true : undefined} aria-describedby="new-password-hint" />
              <span id="new-password-hint" className="help">{PASSWORD_HINT}</span>
              {fieldErrors.password && <span className="field-error">{fieldErrors.password}</span>}
            </div>
          </div>
          <button type="submit" className="primary" disabled={busy}>Create user</button>
        </fieldset>
      </form>

      {pending?.kind === 'disable' && (
        <Confirm title="Disable user" confirmLabel="Disable user" onConfirm={() => void confirm()} onCancel={closeDialog}>
          <p>{pending.user.username} will no longer be able to sign in. Their history is kept.</p>
        </Confirm>
      )}
      {pending?.kind === 'delete' && (
        <Confirm title="Delete user" danger confirmLabel="Delete user" onConfirm={() => void confirm()} onCancel={closeDialog}>
          <p>Delete {pending.user.username}? This cannot be undone. A user with history cannot be deleted, disable them instead.</p>
        </Confirm>
      )}
      {pending?.kind === 'reset' && (
        <Confirm title={`Reset password of ${pending.user.username}`} confirmLabel="Reset password" busy={busy} onConfirm={() => void confirm()} onCancel={closeDialog}>
          <p>The user is signed out and must use the new password.</p>
          <div className="field">
            <label htmlFor="reset-password">New password</label>
            <input id="reset-password" type="password" value={newPassword} autoComplete="new-password"
                   onChange={(e) => setNewPassword(e.target.value)} aria-describedby="reset-hint" />
            <span id="reset-hint" className="help">{PASSWORD_HINT}</span>
            {resetError && <span className="field-error">{resetError}</span>}
          </div>
        </Confirm>
      )}
    </main>
  );
}
