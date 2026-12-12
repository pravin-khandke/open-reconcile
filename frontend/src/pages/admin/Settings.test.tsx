/// <reference types="vite/client" />
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { SETTING_DEFINITIONS } from '../../settingsDefinition';
import { adminFetch, renderApp } from '../../testUtils';

afterEach(() => vi.unstubAllGlobals());

const DEFAULTS: Record<string, string> = Object.fromEntries(SETTING_DEFINITIONS.map((d) => [d.key, d.default]));

function serve(extra?: (c: { method: string; path: string; body: unknown }) => { status?: number; json?: unknown } | undefined) {
  return adminFetch((c) => {
    const r = extra?.(c);
    if (r) return r;
    if (c.path === '/api/admin/settings' && c.method === 'GET') return { json: DEFAULTS };
    return undefined;
  });
}

async function open() {
  renderApp('/admin/settings');
  await screen.findByLabelText(/amount tolerance/i);
}

async function setValue(label: RegExp, value: string) {
  const input = screen.getByLabelText(label);
  await userEvent.clear(input);
  if (value) await userEvent.type(input, value);
}

describe('Settings', () => {
  it('settings_form_rejects_negative_tolerance', async () => {
    const mock = serve();
    await open();
    await setValue(/amount tolerance/i, '-1');
    await userEvent.click(screen.getByRole('button', { name: 'Save settings' }));
    expect(await screen.findByText(/must be a non-negative decimal/i)).toBeInTheDocument();
    expect(mock.mutating()).toHaveLength(0);
  });

  it('low_confidence_not_below_high_is_rejected', async () => {
    const mock = serve();
    await open();
    await setValue(/confidence high/i, '0.50');
    await setValue(/confidence low/i, '0.50');
    await userEvent.click(screen.getByRole('button', { name: 'Save settings' }));
    expect(await screen.findByText(/must be lower than/i)).toBeInTheDocument();
    expect(mock.mutating()).toHaveLength(0);
  });

  it('renders_every_group_and_key', async () => {
    serve();
    await open();
    for (const g of ['Matching', 'Currencies', 'Folders', 'OCR', 'Audit', 'Data']) {
      expect(screen.getByRole('group', { name: g })).toBeInTheDocument();
    }
    for (const d of SETTING_DEFINITIONS) expect(screen.getByLabelText(d.label)).toBeInTheDocument();
    expect(screen.getAllByText(/the server checks this path/i).length).toBeGreaterThan(0);
  });

  it('save_sends_only_changed_keys_with_the_ajax_header', async () => {
    const mock = serve((c) => (c.method === 'PUT' ? { json: { ...DEFAULTS, AMOUNT_TOLERANCE: '1.50' } } : undefined));
    await open();
    await setValue(/amount tolerance/i, '1.50');
    await userEvent.click(screen.getByRole('button', { name: 'Save settings' }));
    await waitFor(() => expect(mock.mutating()).toHaveLength(1));
    const put = mock.mutating()[0];
    expect(put.method).toBe('PUT');
    expect(put.body).toEqual({ AMOUNT_TOLERANCE: '1.50' });
    expect(put.headers['x-requested-with']).toBe('XMLHttpRequest');
    expect(await screen.findByText(/settings saved/i)).toBeInTheDocument();
  });

  it('saving_without_changes_sends_nothing', async () => {
    const mock = serve();
    await open();
    await userEvent.click(screen.getByRole('button', { name: 'Save settings' }));
    expect(await screen.findByText(/nothing to save/i)).toBeInTheDocument();
    expect(mock.mutating()).toHaveLength(0);
  });

  it('shows_the_server_field_error_next_to_the_field', async () => {
    serve((c) =>
      c.method === 'PUT' ? { status: 400, json: { errors: { INBOUND_PATH: 'must be an absolute path' } } } : undefined);
    await open();
    await setValue(/inbound folder/i, '/data/in2');
    await userEvent.click(screen.getByRole('button', { name: 'Save settings' }));
    expect(await screen.findByText('must be an absolute path')).toBeInTheDocument();
    expect(screen.getByLabelText(/inbound folder/i)).toHaveAttribute('aria-invalid', 'true');
  });

  it('client_definition_has_exactly_the_keys_of_the_backend_setting_key_enum', () => {
    const files = import.meta.glob('../../../../backend/src/main/java/com/openreconcile/admin/SettingKey.java', {
      query: '?raw', import: 'default', eager: true,
    }) as Record<string, string>;
    const source = Object.values(files)[0];
    expect(source).toBeDefined();
    const head = source.slice(source.indexOf('enum SettingKey'), source.indexOf(';', source.indexOf('enum SettingKey')));
    const serverKeys = [...head.matchAll(/([A-Z_]+)\("([^"]*)"\)/g)].map((m) => [m[1], m[2]]);
    expect(serverKeys.length).toBeGreaterThan(10);
    expect(SETTING_DEFINITIONS.map((d) => [d.key, d.default]).sort()).toEqual(serverKeys.sort());
  });

  it('ocr_route_is_a_select_with_the_two_routes_and_saves_the_chosen_value', async () => {
    const mock = serve((c) => (c.method === 'PUT' ? { json: { ...DEFAULTS, OCR_ENGINE: 'AI' } } : undefined));
    await open();
    const select = screen.getByLabelText(/ocr route/i);
    expect(select.tagName).toBe('SELECT');
    expect(Array.from((select as HTMLSelectElement).options).map((o) => o.value)).toEqual(['TESSERACT', 'AI']);
    await userEvent.selectOptions(select, 'AI');
    await userEvent.click(screen.getByRole('button', { name: 'Save settings' }));
    await waitFor(() => expect(mock.mutating()).toHaveLength(1));
    expect(mock.mutating()[0].body).toEqual({ OCR_ENGINE: 'AI' });
  });

  it('ai_audit_setting_is_a_choice_and_its_record_limit_is_a_number', async () => {
    serve();
    await open();
    const audit = screen.getByLabelText(/^ai audit$/i);
    expect(Array.from((audit as HTMLSelectElement).options).map((o) => o.value)).toEqual(['false', 'true']);
    expect(screen.getByLabelText(/ai audit record limit/i)).toHaveAttribute('type', 'text');
    expect(screen.getByText(/deterministic rules always run without ai/i)).toBeInTheDocument();
  });

  it('ocr_route_help_explains_the_cost_difference', async () => {
    serve();
    await open();
    expect(screen.getByText(/no per page ai service cost/i)).toBeInTheDocument();
  });
});
