import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { InputProfile, OutputProfile } from '../../types';
import { adminFetch, renderApp, type Handler } from '../../testUtils';

afterEach(() => vi.unstubAllGlobals());

const input = (over: Partial<InputProfile> = {}): InputProfile => ({
  id: 5, version: 2, name: 'HDFC', kind: 'BANK_STATEMENT', format: 'CSV', delimiter: ',', hasHeader: true,
  dateFormat: 'dd/MM/yyyy', columnMap: { AMOUNT: 'Amount', DATE: 'Date' }, ...over,
});
const output = (over: Partial<OutputProfile> = {}): OutputProfile => ({
  id: 4, version: 7, name: 'ERP CSV', format: 'CSV', delimiter: ',', header: true, dateFormat: 'yyyy-MM-dd', encoding: 'UTF-8',
  utf8Bom: false, decimalSeparator: '.',
  columns: [{ field: 'PAYER', label: 'Payer' }, { field: 'APPLIED_AMOUNT', label: 'Amount' }], ...over,
}) ;

function serve(extra?: Handler) {
  return adminFetch((c) =>
    extra?.(c) ??
    (c.path === '/api/admin/input-profiles' && c.method === 'GET' ? { json: [input()] } : undefined) ??
    (c.path === '/api/admin/output-profiles' && c.method === 'GET' ? { json: [output()] } : undefined));
}

const openOutput = async () => {
  renderApp('/admin/profiles');
  await userEvent.click(await screen.findByRole('tab', { name: 'Output profiles' }));
  await screen.findByRole('cell', { name: 'ERP CSV' });
};

describe('Profiles', () => {
  it('lists_input_profiles_by_default_with_an_export_button_not_a_navigation_link', async () => {
    serve();
    renderApp('/admin/profiles');
    expect(await screen.findByRole('cell', { name: 'HDFC' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /export json of hdfc/i })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: /export json/i })).toBeNull();
  });

  describe('download', () => {
    const stubUrl = () => {
      const create = vi.fn(() => 'blob:fake');
      const revoke = vi.fn();
      urlOriginals = { create: URL.createObjectURL, revoke: URL.revokeObjectURL };
      URL.createObjectURL = create;
      URL.revokeObjectURL = revoke;
      const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
        clicked.push({ href: this.href, download: this.download });
      });
      return { create, revoke, click };
    };
    const clicked: { href: string; download: string }[] = [];
    let urlOriginals: { create: typeof URL.createObjectURL; revoke: typeof URL.revokeObjectURL } | undefined;

    afterEach(() => {
      if (urlOriginals) {
        URL.createObjectURL = urlOriginals.create;
        URL.revokeObjectURL = urlOriginals.revoke;
        urlOriginals = undefined;
      }
      clicked.length = 0;
      vi.restoreAllMocks();
    });

    it('fetches_the_file_and_saves_it_under_the_sanitized_server_file_name_then_revokes_the_url', async () => {
      const { create, revoke } = stubUrl();
      const mock = serve((c) => (c.path === '/api/admin/output-profiles/4/export'
        ? { text: '{"schemaVersion":1}', headers: { 'Content-Disposition': "attachment; filename*=UTF-8''..%2F..%2Fevil%20name.output-profile.json" } }
        : undefined));
      await openOutput();
      await userEvent.click(screen.getByRole('button', { name: 'Export JSON of ERP CSV' }));
      await waitFor(() => expect(clicked).toHaveLength(1));
      expect(clicked[0].download).toBe('evil_name.output-profile.json');
      expect(clicked[0].href).toBe('blob:fake');
      expect(create).toHaveBeenCalledTimes(1);
      await waitFor(() => expect(revoke).toHaveBeenCalledWith('blob:fake'), { timeout: 3000 });
      expect(mock.calls.find((c) => c.path.endsWith('/export'))?.method).toBe('GET');
    });

    it('shows_a_403_instead_of_navigating', async () => {
      const { create } = stubUrl();
      serve((c) => (c.path === '/api/admin/output-profiles/4/export' ? { status: 403, json: { error: 'forbidden' } } : undefined));
      await openOutput();
      await userEvent.click(screen.getByRole('button', { name: 'Export JSON of ERP CSV' }));
      expect(await screen.findByText('forbidden')).toBeInTheDocument();
      expect(create).not.toHaveBeenCalled();
      expect(clicked).toHaveLength(0);
    });

    it('a_401_returns_the_app_to_login', async () => {
      stubUrl();
      serve((c) => (c.path === '/api/admin/output-profiles/4/export' ? { status: 401, json: { error: 'unauthorized' } } : undefined));
      await openOutput();
      await userEvent.click(screen.getByRole('button', { name: 'Export JSON of ERP CSV' }));
      expect(await screen.findByRole('button', { name: 'Sign in' })).toBeInTheDocument();
    });
  });

  it('output_column_reorder_sends_the_new_order_with_the_version', async () => {
    const mock = serve((c) => (c.method === 'PUT' ? { json: output({ version: 8 }) } : undefined));
    await openOutput();
    await userEvent.click(screen.getByRole('button', { name: 'Edit ERP CSV' }));
    const first = screen.getByRole('group', { name: 'Column 1' });
    expect(within(first).getByRole('button', { name: /move up/i })).toBeDisabled();
    await userEvent.click(within(first).getByRole('button', { name: /move down/i }));
    expect(within(screen.getByRole('group', { name: 'Column 1' })).getByLabelText('Label')).toHaveValue('Amount');
    await userEvent.click(screen.getByRole('button', { name: 'Save profile' }));
    await waitFor(() => expect(mock.mutating()).toHaveLength(1));
    const put = mock.mutating()[0];
    expect(put.method).toBe('PUT');
    expect(put.path).toBe('/api/admin/output-profiles/4');
    expect(put.headers['x-requested-with']).toBe('XMLHttpRequest');
    expect(put.body).toMatchObject({
      version: 7, name: 'ERP CSV', format: 'CSV', header: true, utf8Bom: false,
      columns: [{ field: 'APPLIED_AMOUNT', label: 'Amount' }, { field: 'PAYER', label: 'Payer' }],
    });
  });

  it('a_409_version_conflict_is_shown', async () => {
    serve((c) => (c.method === 'PUT'
      ? { status: 409, json: { error: 'the profile was changed by someone else, reload it and apply your change again', code: 'VERSION_CONFLICT' } }
      : undefined));
    await openOutput();
    await userEvent.click(screen.getByRole('button', { name: 'Edit ERP CSV' }));
    await userEvent.click(screen.getByRole('button', { name: 'Save profile' }));
    expect(await screen.findByText(/changed by someone else/i)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Reload profiles' })).toBeInTheDocument();
  });

  it('shows_server_field_errors_next_to_the_fields', async () => {
    serve((c) => (c.method === 'POST'
      ? { status: 400, json: { error: 'validation failed', code: 'INVALID', errors: { name: 'name is required', 'columnMap.AMOUNT': 'column reference must not be empty' } } }
      : undefined));
    renderApp('/admin/profiles');
    await userEvent.click(await screen.findByRole('button', { name: 'New input profile' }));
    await userEvent.click(screen.getByRole('button', { name: 'Save profile' }));
    expect(await screen.findByText('name is required')).toBeInTheDocument();
    expect(screen.getByText('column reference must not be empty')).toBeInTheDocument();
  });

  it('creates_an_input_profile_from_the_column_mapping_editor', async () => {
    const mock = serve((c) => (c.method === 'POST' ? { status: 201, json: input({ id: 6, name: 'ICICI' }) } : undefined));
    renderApp('/admin/profiles');
    await userEvent.click(await screen.findByRole('button', { name: 'New input profile' }));
    await userEvent.type(screen.getByLabelText('Name'), 'ICICI');
    await userEvent.clear(screen.getByLabelText('Date format'));
    await userEvent.type(screen.getByLabelText('Date format'), 'dd-MM-yyyy');
    await userEvent.click(screen.getByRole('button', { name: 'Add mapping' }));
    await userEvent.selectOptions(screen.getByLabelText('Target field 1'), 'AMOUNT');
    await userEvent.type(screen.getByLabelText('Source column 1'), 'Amt');
    await userEvent.click(screen.getByRole('button', { name: 'Save profile' }));
    await waitFor(() => expect(mock.mutating()).toHaveLength(1));
    expect(mock.mutating()[0].path).toBe('/api/admin/input-profiles');
    expect(mock.mutating()[0].body).toMatchObject({
      name: 'ICICI', kind: 'BANK_STATEMENT', format: 'CSV', delimiter: ',', hasHeader: true, dateFormat: 'dd-MM-yyyy', columnMap: { AMOUNT: 'Amt' },
    });
    expect(mock.mutating()[0].body).not.toHaveProperty('version');
  });

  it('delete_confirms_and_shows_the_in_use_refusal', async () => {
    const mock = serve((c) => (c.method === 'DELETE'
      ? { status: 409, json: { error: 'this profile was used by 3 export batch(es) and cannot be deleted', code: 'IN_USE' } }
      : undefined));
    await openOutput();
    await userEvent.click(screen.getByRole('button', { name: 'Delete ERP CSV' }));
    expect(mock.mutating()).toHaveLength(0);
    await userEvent.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: 'Delete profile' }));
    expect(await screen.findByText(/used by 3 export batch/i)).toBeInTheDocument();
    expect(mock.mutating()[0].headers['x-requested-with']).toBe('XMLHttpRequest');
  });

  it('json_import_sends_multipart_with_the_header_and_the_rename_flag', async () => {
    const mock = serve((c) => (c.method === 'POST' ? { status: 201, json: output({ id: 9, name: 'ERP CSV 2' }) } : undefined));
    await openOutput();
    await userEvent.upload(screen.getByLabelText('Profile JSON file'), new File(['{"schemaVersion":1}'], 'p.json', { type: 'application/json' }));
    await userEvent.click(screen.getByLabelText(/rename if the name is taken/i));
    await userEvent.click(screen.getByRole('button', { name: 'Import JSON' }));
    await waitFor(() => expect(mock.mutating()).toHaveLength(1));
    const post = mock.mutating()[0];
    expect(post.path).toBe('/api/admin/output-profiles/import?rename=true');
    expect(post.headers['x-requested-with']).toBe('XMLHttpRequest');
    expect(post.headers['content-type']).toBeUndefined();
    expect((post.form?.get('file') as File).name).toBe('p.json');
  });

  it('json_import_without_rename_has_no_query_and_shows_a_schema_version_error', async () => {
    const mock = serve((c) => (c.method === 'POST'
      ? { status: 400, json: { error: 'validation failed', code: 'INVALID', errors: { schemaVersion: 'unsupported schemaVersion 9, this server reads version 1' } } }
      : undefined));
    await openOutput();
    await userEvent.upload(screen.getByLabelText('Profile JSON file'), new File(['{}'], 'p.json'));
    await userEvent.click(screen.getByRole('button', { name: 'Import JSON' }));
    expect(await screen.findByText(/unsupported schemaVersion 9/i, { selector: '.field-error' })).toBeInTheDocument();
    expect(mock.mutating()[0].path).toBe('/api/admin/output-profiles/import');
  });
});
