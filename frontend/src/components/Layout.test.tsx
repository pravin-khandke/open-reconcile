import { screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { adminFetch, mockFetch, queuePage, renderApp } from '../testUtils';

afterEach(() => vi.unstubAllGlobals());

const queue = (c: { path: string }) => (c.path.startsWith('/api/review/queue') ? { json: queuePage([]) } : undefined);

describe('navigation', () => {
  it('admin_menu_hidden_for_reviewer', async () => {
    mockFetch(queue);
    renderApp('/');
    const nav = await screen.findByRole('navigation', { name: 'Main' });
    for (const name of ['Review', 'Imports', 'Export', 'Audit']) {
      expect(await screen.findByRole('link', { name })).toBeInTheDocument();
    }
    for (const name of ['Settings', 'Users', 'Profiles', 'Plugins']) {
      expect(screen.queryByRole('link', { name })).not.toBeInTheDocument();
    }
    expect(nav).toBeInTheDocument();
  });

  it('admin_menu_is_shown_to_an_admin', async () => {
    adminFetch(queue);
    renderApp('/');
    for (const name of ['Review', 'Imports', 'Export', 'Audit', 'Settings', 'Users', 'Profiles', 'Plugins']) {
      expect(await screen.findByRole('link', { name })).toBeInTheDocument();
    }
  });

  it.each(['/admin/settings', '/admin/users', '/admin/profiles', '/admin/plugins'])(
    'reviewer_visiting_%s_sees_not_authorized_and_no_admin_request_is_made',
    async (path) => {
      const mock = mockFetch(queue);
      renderApp(path);
      expect(await screen.findByRole('heading', { name: /not authorized/i })).toBeInTheDocument();
      expect(mock.calls.filter((c) => c.path.startsWith('/api/admin'))).toHaveLength(0);
    },
  );
});
