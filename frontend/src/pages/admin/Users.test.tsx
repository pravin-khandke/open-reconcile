import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { UserView } from '../../types';
import { adminFetch, renderApp, type Handler } from '../../testUtils';

afterEach(() => vi.unstubAllGlobals());

const user = (over: Partial<UserView> = {}): UserView => ({
  id: 2, username: 'rita', displayName: 'Rita', role: 'REVIEWER', enabled: true, createdAt: '2025-05-01T10:00:00Z', ...over,
});
const ADA = user({ id: 1, username: 'ada', displayName: null, role: 'ADMIN' });

function serve(extra?: Handler, users: UserView[] = [ADA, user()]) {
  return adminFetch((c) => extra?.(c) ?? (c.path === '/api/admin/users' && c.method === 'GET' ? { json: users } : undefined));
}

async function open() {
  renderApp('/admin/users');
  await screen.findByRole('cell', { name: 'rita' });
}

const row = (name: string) => screen.getByRole('row', { name: new RegExp(name) });

describe('Users', () => {
  it('lists_users_and_disables_actions_on_self_with_an_explanation', async () => {
    serve();
    await open();
    const own = row('ada');
    expect(within(own).getByRole('button', { name: /disable/i })).toBeDisabled();
    expect(within(own).getByRole('button', { name: /delete/i })).toBeDisabled();
    expect(within(own).getByRole('button', { name: /reset password/i })).toBeDisabled();
    expect(within(own).getByText(/this is you/i)).toBeInTheDocument();
    expect(within(row('rita')).getByRole('button', { name: /disable/i })).toBeEnabled();
  });

  it('create_rejects_a_short_password_without_a_request', async () => {
    const mock = serve();
    await open();
    await userEvent.type(screen.getByLabelText('Username'), 'newbie');
    await userEvent.type(screen.getByLabelText('Password'), 'short');
    await userEvent.click(screen.getByRole('button', { name: 'Create user' }));
    expect(await screen.findByText(/at least 12 characters/i, { selector: '.field-error' })).toBeInTheDocument();
    expect(mock.mutating()).toHaveLength(0);
  });

  it('create_rejects_a_password_over_72_bytes_even_when_it_is_few_characters', async () => {
    const mock = serve();
    await open();
    await userEvent.type(screen.getByLabelText('Username'), 'newbie');
    await userEvent.type(screen.getByLabelText('Password'), '€'.repeat(30));
    await userEvent.click(screen.getByRole('button', { name: 'Create user' }));
    expect(await screen.findByText(/at most 72 bytes/i, { selector: '.field-error' })).toBeInTheDocument();
    expect(mock.mutating()).toHaveLength(0);
  });

  it('create_sends_the_body_with_the_header_and_clears_the_password', async () => {
    const mock = serve((c) => (c.method === 'POST' ? { status: 201, json: user({ id: 3, username: 'newbie' }) } : undefined));
    await open();
    await userEvent.type(screen.getByLabelText('Username'), 'newbie');
    await userEvent.type(screen.getByLabelText('Password'), 'a long enough pass');
    await userEvent.click(screen.getByRole('button', { name: 'Create user' }));
    await waitFor(() => expect(mock.mutating()).toHaveLength(1));
    const post = mock.mutating()[0];
    expect(post.path).toBe('/api/admin/users');
    expect(post.headers['x-requested-with']).toBe('XMLHttpRequest');
    expect(post.body).toMatchObject({ username: 'newbie', password: 'a long enough pass', role: 'REVIEWER' });
    await waitFor(() => expect(screen.getByLabelText('Password')).toHaveValue(''));
    expect(screen.getByLabelText('Username')).toHaveValue('');
    expect(document.body.textContent).not.toContain('a long enough pass');
  });

  it('disable_asks_for_confirmation_first', async () => {
    let disabled = false;
    const mock = adminFetch((c) => {
      if (c.path === '/api/admin/users/2/disable') {
        disabled = true;
        return { json: user({ enabled: false }) };
      }
      return c.path === '/api/admin/users' ? { json: [ADA, user({ enabled: !disabled })] } : undefined;
    });
    await open();
    await userEvent.click(within(row('rita')).getByRole('button', { name: /disable/i }));
    expect(mock.mutating()).toHaveLength(0);
    await userEvent.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: 'Disable user' }));
    await waitFor(() => expect(mock.mutating()).toHaveLength(1));
    expect(mock.mutating()[0].headers['x-requested-with']).toBe('XMLHttpRequest');
    expect(await screen.findByText('disabled')).toBeInTheDocument();
  });

  it('delete_conflict_shows_the_has_history_message', async () => {
    serve((c) => (c.method === 'DELETE' ? { status: 409, json: { error: 'this user has audit history', code: 'HAS_HISTORY' } } : undefined));
    await open();
    await userEvent.click(within(row('rita')).getByRole('button', { name: /delete/i }));
    await userEvent.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: 'Delete user' }));
    expect(await screen.findByText(/has history: disable instead/i)).toBeInTheDocument();
  });

  it('reset_password_validates_then_sends_and_clears_it', async () => {
    const mock = serve((c) => (c.method === 'PUT' ? { json: { status: 'password reset' } } : undefined));
    await open();
    await userEvent.click(within(row('rita')).getByRole('button', { name: /reset password/i }));
    const dialog = screen.getByRole('alertdialog');
    await userEvent.type(within(dialog).getByLabelText('New password'), 'tiny');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Reset password' }));
    expect(within(dialog).getByText(/at least 12 characters/i, { selector: '.field-error' })).toBeInTheDocument();
    expect(mock.mutating()).toHaveLength(0);
    await userEvent.clear(within(dialog).getByLabelText('New password'));
    await userEvent.type(within(dialog).getByLabelText('New password'), 'another long secret');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Reset password' }));
    await waitFor(() => expect(mock.mutating()).toHaveLength(1));
    expect(mock.mutating()[0].path).toBe('/api/admin/users/2/password');
    expect(mock.mutating()[0].body).toEqual({ password: 'another long secret' });
    await waitFor(() => expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument());
    expect(document.body.textContent).not.toContain('another long secret');
  });

  it('changing_a_role_sends_the_put_with_the_current_enabled_flag', async () => {
    const mock = serve((c) => (c.method === 'PUT' ? { json: user({ role: 'ADMIN' }) } : undefined));
    await open();
    await userEvent.selectOptions(screen.getByLabelText('Role of rita'), 'ADMIN');
    await waitFor(() => expect(mock.mutating()).toHaveLength(1));
    expect(mock.mutating()[0].body).toMatchObject({ role: 'ADMIN', enabled: true });
  });

  it('a_401_returns_the_app_to_login', async () => {
    serve((c) => (c.method === 'POST' && c.path.endsWith('/enable') ? { status: 401, json: { error: 'unauthorized' } } : undefined),
      [ADA, user({ enabled: false })]);
    await open();
    await userEvent.click(within(row('rita')).getByRole('button', { name: /enable/i }));
    expect(await screen.findByRole('button', { name: 'Sign in' })).toBeInTheDocument();
  });
});
