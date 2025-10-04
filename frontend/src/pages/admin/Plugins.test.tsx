import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { PluginView } from '../../types';
import { adminFetch, renderApp, type Handler } from '../../testUtils';

afterEach(() => vi.unstubAllGlobals());

const plugin = (over: Partial<PluginView> = {}): PluginView => ({
  id: 'nacha', name: 'NACHA', version: '1.0', source: 'BUILTIN', fileTypes: ['ach', 'txt'], enabled: true, loadError: null, toggleable: true, ...over,
});
const FAILED = plugin({ id: 'bad.jar', name: 'bad.jar', version: '', source: 'JAR', fileTypes: [], enabled: false,
  loadError: '<img src=x onerror=alert(1)> could not be loaded', toggleable: false });

function serve(extra?: Handler, list: PluginView[] = [plugin(), plugin({ id: 'tabular', name: 'Tabular', fileTypes: ['csv'] }), FAILED]) {
  return adminFetch((c) => extra?.(c) ?? (c.path === '/api/admin/plugins' && c.method === 'GET' ? { json: list } : undefined));
}

describe('Plugins', () => {
  it('lists_plugins_with_badges_and_file_types_and_explains_how_jars_are_installed', async () => {
    serve();
    renderApp('/admin/plugins');
    const row = await screen.findByRole('row', { name: /NACHA/ });
    expect(within(row).getByText('BUILTIN')).toBeInTheDocument();
    expect(within(row).getByText(/ach, txt/)).toBeInTheDocument();
    expect(screen.getByText(/placing them in the plugins folder/i)).toBeInTheDocument();
  });

  it('failed_jar_shows_the_load_error_as_text_and_no_toggle', async () => {
    serve();
    renderApp('/admin/plugins');
    const row = await screen.findByRole('row', { name: /bad\.jar/ });
    expect(within(row).getByText(/onerror=alert\(1\)/)).toBeInTheDocument();
    expect(row.querySelector('img')).toBeNull();
    expect(within(row).queryByRole('checkbox')).toBeNull();
    expect(within(row).queryByRole('button')).toBeNull();
  });

  it('toggle_sends_a_put_with_the_header', async () => {
    const mock = serve((c) => (c.method === 'PUT' ? { json: plugin({ id: 'tabular', name: 'Tabular', enabled: false }) } : undefined));
    renderApp('/admin/plugins');
    await userEvent.click(await screen.findByRole('checkbox', { name: 'Enabled: Tabular' }));
    await waitFor(() => expect(mock.mutating()).toHaveLength(1));
    const put = mock.mutating()[0];
    expect(put.method).toBe('PUT');
    expect(put.path).toBe('/api/admin/plugins/tabular/enabled');
    expect(put.body).toEqual({ enabled: false });
    expect(put.headers['x-requested-with']).toBe('XMLHttpRequest');
  });

  it('shows_the_409_refusal_and_keeps_the_toggle_state', async () => {
    serve((c) => (c.method === 'PUT' ? { status: 409, json: { error: 'at least one parser must stay enabled', code: 'LAST_PARSER' } } : undefined));
    renderApp('/admin/plugins');
    const box = await screen.findByRole('checkbox', { name: 'Enabled: Tabular' });
    await userEvent.click(box);
    expect(await screen.findByText('at least one parser must stay enabled')).toBeInTheDocument();
    expect(box).toBeChecked();
  });
});
