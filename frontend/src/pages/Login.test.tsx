import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { mockFetch, queuePage, renderApp } from '../testUtils';

afterEach(() => vi.unstubAllGlobals());

describe('Login', () => {
  it('unauthenticated_users_are_sent_to_login', async () => {
    mockFetch((c) => (c.path === '/api/me' ? { status: 401, json: { error: 'unauthorized' } } : undefined));
    renderApp('/');
    expect(await screen.findByRole('button', { name: 'Sign in' })).toBeInTheDocument();
  });

  it('a_failed_login_shows_one_generic_message_and_sends_the_ajax_header', async () => {
    const mock = mockFetch((c) => {
      if (c.path === '/api/me') return { status: 401, json: { error: 'unauthorized' } };
      if (c.path === '/api/login') return { status: 401, json: { error: 'invalid credentials' } };
      return undefined;
    });
    renderApp('/login');
    await userEvent.type(await screen.findByLabelText('Username'), 'nobody');
    await userEvent.type(screen.getByLabelText('Password'), 'wrong');
    await userEvent.click(screen.getByRole('button', { name: 'Sign in' }));
    await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('Sign in failed. Check your username and password.'));
    expect(mock.mutating()[0].headers['x-requested-with']).toBe('XMLHttpRequest');
    expect(localStorage.length).toBe(0);
  });

  it('a_successful_login_fetches_the_user_and_logout_posts', async () => {
    let loggedIn = false;
    const mock = mockFetch((c) => {
      if (c.path === '/api/me') return loggedIn ? { json: { username: 'rita', role: 'REVIEWER' } } : { status: 401, json: {} };
      if (c.path === '/api/login') {
        loggedIn = true;
        return { json: { username: 'rita', role: 'REVIEWER' } };
      }
      if (c.path === '/api/logout') {
        loggedIn = false;
        return { json: { status: 'logged out' } };
      }
      if (c.path.startsWith('/api/review/queue')) return { json: queuePage([]) };
      return undefined;
    });
    renderApp('/login');
    await userEvent.type(await screen.findByLabelText('Username'), 'rita');
    await userEvent.type(screen.getByLabelText('Password'), 'secret');
    await userEvent.click(screen.getByRole('button', { name: 'Sign in' }));
    expect(await screen.findByText(/rita \(REVIEWER\)/)).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Sign out' }));
    expect(await screen.findByRole('button', { name: 'Sign in' })).toBeInTheDocument();
    const logout = mock.mutating().find((c) => c.path === '/api/logout');
    expect(logout?.method).toBe('POST');
    expect(logout?.headers['x-requested-with']).toBe('XMLHttpRequest');
  });
});
