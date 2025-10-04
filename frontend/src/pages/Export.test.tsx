import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { OutputProfile } from '../types';
import { adminFetch, mockFetch, queuePage, renderApp, type Handler } from '../testUtils';

afterEach(() => vi.unstubAllGlobals());

const profile = (over: Partial<OutputProfile> = {}): OutputProfile => ({
  id: 4, version: 1, name: 'ERP CSV', format: 'CSV', delimiter: ',', header: true, dateFormat: 'yyyy-MM-dd', encoding: 'UTF-8',
  utf8Bom: false, decimalSeparator: '.', columns: [{ field: 'PAYER', label: 'Payer' }], ...over,
});
const approved = { ...queuePage([]), totalElements: 3 };

const base = (extra?: Handler): Handler => (c) =>
  extra?.(c) ??
  (c.path === '/api/admin/output-profiles' ? { json: [profile()] } : undefined) ??
  (c.path.startsWith('/api/review/queue?status=APPROVED') ? { json: approved } : undefined);

async function openAdmin(extra?: Handler) {
  const mock = adminFetch(base(extra));
  renderApp('/export');
  await screen.findByRole('option', { name: 'ERP CSV' });
  return mock;
}

const startExport = async () => {
  await userEvent.click(screen.getByRole('button', { name: 'Export' }));
  return screen.getByRole('alertdialog');
};

describe('Export', () => {
  it('shows_the_approved_count', async () => {
    await openAdmin();
    expect(await screen.findByText(/3 approved payments/i)).toBeInTheDocument();
  });

  it('asks_for_confirmation_before_posting_then_shows_the_summary', async () => {
    const mock = await openAdmin((c) =>
      c.method === 'POST' ? { json: { batchId: 12, fileName: 'payments-12.csv', rows: 5, payments: 3, message: null } } : undefined);
    await screen.findByText(/3 approved payments/i);
    const dialog = await startExport();
    expect(dialog).toHaveTextContent(/marks 3 payments as exported/i);
    expect(mock.mutating()).toHaveLength(0);
    await userEvent.click(within(dialog).getByRole('button', { name: 'Export now' }));
    await waitFor(() => expect(mock.mutating()).toHaveLength(1));
    const post = mock.mutating()[0];
    expect(post.path).toBe('/api/export');
    expect(post.body).toEqual({ outputProfileId: 4 });
    expect(post.headers['x-requested-with']).toBe('XMLHttpRequest');
    const result = await screen.findByRole('region', { name: 'Export result' });
    expect(result).toHaveTextContent('12');
    expect(result).toHaveTextContent('payments-12.csv');
    expect(result).toHaveTextContent(/5 rows/);
    expect(result).toHaveTextContent(/3 payments/);
  });

  it('cancel_sends_nothing', async () => {
    const mock = await openAdmin();
    await screen.findByText(/3 approved payments/i);
    const dialog = await startExport();
    await userEvent.click(within(dialog).getByRole('button', { name: 'Cancel' }));
    expect(screen.queryByRole('alertdialog')).toBeNull();
    expect(mock.mutating()).toHaveLength(0);
  });

  it('double_click_on_confirm_sends_one_request', async () => {
    const mock = await openAdmin((c) =>
      c.method === 'POST' ? { json: { batchId: 1, fileName: 'a.csv', rows: 1, payments: 1, message: null } } : undefined);
    await screen.findByText(/3 approved payments/i);
    const dialog = await startExport();
    await userEvent.dblClick(within(dialog).getByRole('button', { name: 'Export now' }));
    await screen.findByRole('region', { name: 'Export result' });
    expect(mock.mutating()).toHaveLength(1);
  });

  it.each([
    [422, 'UNREPRESENTABLE_CHARACTER', 'the character U+20AC cannot be written in ISO-8859-1'],
    [500, 'PUBLISH_FAILED', 'the export was saved as batch 7 and its payments are EXPORTED, but the file could not be put in the outbound folder.'],
    [500, 'PUBLISHED_FLAG_PENDING', 'the file of batch 7 IS in the outbound folder, but the batch could not be marked as published. Do not re-export it.'],
  ])('shows_the_server_error_%i_%s_verbatim', async (status, code, text) => {
    await openAdmin((c) => (c.method === 'POST' ? { status, json: { error: text, code } } : undefined));
    await screen.findByText(/3 approved payments/i);
    const dialog = await startExport();
    await userEvent.click(within(dialog).getByRole('button', { name: 'Export now' }));
    const alert = await screen.findByText(text);
    expect(alert).toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent(code);
  });

  it('re_export_confirms_with_a_second_file_warning_and_hides_force_at_first', async () => {
    const mock = await openAdmin((c) =>
      c.path === '/api/export/batches/9/re-export' ? { json: { batchId: 9, fileName: 'again.csv', rows: 2, payments: 1, message: null } } : undefined);
    await userEvent.type(screen.getByLabelText('Batch id'), '9');
    expect(screen.queryByLabelText(/force/i)).toBeNull();
    await userEvent.click(screen.getByRole('button', { name: 'Re-export batch' }));
    const dialog = screen.getByRole('alertdialog');
    expect(dialog).toHaveTextContent(/second file/i);
    expect(dialog).toHaveTextContent(/import it again/i);
    expect(mock.mutating()).toHaveLength(0);
    await userEvent.click(within(dialog).getByRole('button', { name: 'Re-export now' }));
    await waitFor(() => expect(mock.mutating()).toHaveLength(1));
    expect(mock.mutating()[0].body).toEqual({ outputProfileId: 4 });
    expect(mock.mutating()[0].headers['x-requested-with']).toBe('XMLHttpRequest');
  });

  it('force_is_offered_only_after_file_maybe_delivered_and_with_a_strong_warning', async () => {
    let forced = false;
    const mock = await openAdmin((c) => {
      if (c.path !== '/api/export/batches/9/re-export') return undefined;
      if ((c.body as { force?: boolean }).force) {
        forced = true;
        return { json: { batchId: 9, fileName: 'again.csv', rows: 2, payments: 1, message: null } };
      }
      return { status: 409, json: { error: 'the file of batch 9 is missing and may already have been delivered', code: 'FILE_MAYBE_DELIVERED' } };
    });
    await userEvent.type(screen.getByLabelText('Batch id'), '9');
    await userEvent.click(screen.getByRole('button', { name: 'Re-export batch' }));
    await userEvent.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: 'Re-export now' }));
    expect(await screen.findByText(/may already have been delivered/i)).toBeInTheDocument();
    const force = await screen.findByLabelText(/force/i);
    expect(screen.getByText(/check the erp first/i)).toBeInTheDocument();
    await userEvent.click(force);
    await userEvent.click(screen.getByRole('button', { name: 'Re-export batch' }));
    await userEvent.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: 'Re-export now' }));
    await waitFor(() => expect(forced).toBe(true));
    expect(mock.mutating()[1].body).toEqual({ outputProfileId: 4, force: true });
  });

  it('reviewers_enter_the_profile_id_because_the_profile_list_is_admin_only', async () => {
    const mock = mockFetch((c) => {
      if (c.path.startsWith('/api/review/queue?status=APPROVED')) return { json: approved };
      if (c.method === 'POST') return { json: { batchId: 3, fileName: 'x.csv', rows: 1, payments: 1, message: null } };
      return undefined;
    });
    renderApp('/export');
    await userEvent.type(await screen.findByLabelText(/output profile id/i), '4');
    await screen.findByText(/3 approved payments/i);
    const dialog = await startExport();
    await userEvent.click(within(dialog).getByRole('button', { name: 'Export now' }));
    await waitFor(() => expect(mock.mutating()[0].body).toEqual({ outputProfileId: 4 }));
    expect(mock.calls.some((c) => c.path.startsWith('/api/admin'))).toBe(false);
  });
});
