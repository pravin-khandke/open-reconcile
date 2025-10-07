import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { BatchItem } from '../types';
import { adminFetch, mockFetch, renderApp, type Handler } from '../testUtils';

afterEach(() => vi.unstubAllGlobals());

const batch = (over: Partial<BatchItem> = {}): BatchItem => ({
  id: 9, profileName: 'Batch profile', fileName: 'payments-9.csv', rows: 2, payments: 1, createdAt: '2025-06-01T10:00:00Z',
  createdBy: 'rita', reExport: false, published: true, sourceBatchId: null, ...over,
});
const page = (content: BatchItem[]) => ({ content, page: 0, size: 20, totalElements: content.length, totalPages: 1 });
const ok = { batchId: 12, fileName: 'payments-12.csv', rows: 5, payments: 3, message: null };

let batches: BatchItem[] = [];

const base = (extra?: Handler): Handler => (c) =>
  extra?.(c) ??
  (c.path === '/api/export/profiles' ? { json: [{ id: 4, name: 'ERP CSV', format: 'CSV' }, { id: 6, name: 'ERP XLSX', format: 'XLSX' }] } : undefined) ??
  (c.path === '/api/export/ready' ? { json: { approvedPayments: 3, approvedAllocations: 5 } } : undefined) ??
  (c.path.startsWith('/api/export/batches?') ? { json: page(batches) } : undefined);

async function open(extra?: Handler, asAdmin = true) {
  batches = [batch()];
  const mock = (asAdmin ? adminFetch : mockFetch)(base(extra));
  renderApp('/export');
  await screen.findByRole('option', { name: 'ERP CSV' });
  await screen.findByRole('cell', { name: 'payments-9.csv' });
  return mock;
}

const startExport = async () => {
  await screen.findByText(/3 approved payments/i);
  await userEvent.click(screen.getByRole('button', { name: 'Export' }));
  return screen.getByRole('alertdialog');
};

describe('Export', () => {
  it('shows_the_ready_count_from_the_ready_endpoint_not_the_review_queue', async () => {
    const mock = await open();
    expect(await screen.findByText(/3 approved payments/i)).toBeInTheDocument();
    expect(screen.getByText(/5 rows/)).toBeInTheDocument();
    expect(mock.calls.some((c) => c.path.startsWith('/api/review/queue'))).toBe(false);
  });

  it('reviewers_get_the_same_profile_dropdown_and_never_call_the_admin_api', async () => {
    const mock = await open(undefined, false);
    expect(screen.getByLabelText('Output profile')).toBeInTheDocument();
    expect(screen.queryByLabelText(/profile id/i)).toBeNull();
    expect(mock.calls.some((c) => c.path.startsWith('/api/admin'))).toBe(false);
  });

  it('asks_for_confirmation_before_posting_then_shows_the_summary_and_refreshes_the_list', async () => {
    const mock = await open((c) => (c.method === 'POST' ? { json: ok } : undefined));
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
    expect(result).toHaveTextContent('payments-12.csv');
    expect(result).toHaveTextContent(/5 rows/);
    expect(result).toHaveTextContent(/3 payments/);
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    expect(mock.calls.filter((c) => c.path.startsWith('/api/export/batches?')).length).toBeGreaterThan(1);
  });

  it('the_confirm_dialog_stays_open_and_busy_until_the_request_resolves', async () => {
    let release: () => void = () => undefined;
    const wait = new Promise<void>((r) => {
      release = r;
    });
    const mock = await open((c) => (c.method === 'POST' ? { json: ok, wait } : undefined));
    const dialog = await startExport();
    await userEvent.click(within(dialog).getByRole('button', { name: 'Export now' }));
    await waitFor(() => expect(mock.mutating()).toHaveLength(1));
    const still = screen.getByRole('alertdialog');
    expect(within(still).getByRole('button', { name: /exporting/i })).toBeDisabled();
    expect(within(still).getByRole('button', { name: 'Cancel' })).toBeDisabled();
    release();
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    expect(await screen.findByRole('region', { name: 'Export result' })).toBeInTheDocument();
  });

  it('cancel_sends_nothing', async () => {
    const mock = await open();
    const dialog = await startExport();
    await userEvent.click(within(dialog).getByRole('button', { name: 'Cancel' }));
    expect(screen.queryByRole('alertdialog')).toBeNull();
    expect(mock.mutating()).toHaveLength(0);
  });

  it('double_click_on_confirm_sends_one_request', async () => {
    const mock = await open((c) => (c.method === 'POST' ? { json: ok } : undefined));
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
    await open((c) => (c.method === 'POST' ? { status, json: { error: text, code } } : undefined));
    const dialog = await startExport();
    await userEvent.click(within(dialog).getByRole('button', { name: 'Export now' }));
    expect(await screen.findByText(text)).toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent(code);
  });

  it('marks_an_unpublished_batch_and_names_the_batch_it_re_exported', async () => {
    batches = [batch({ id: 11, published: false, reExport: true, sourceBatchId: 9, fileName: 'again.csv' })];
    adminFetch(base());
    renderApp('/export');
    const row = await screen.findByRole('row', { name: /again\.csv/ });
    expect(within(row).getByText('not published')).toBeInTheDocument();
    expect(within(row).getByText(/re-export of 9/)).toBeInTheDocument();
  });

  it('re_export_omits_the_profile_by_default_after_a_confirm_dialog_with_the_second_file_warning', async () => {
    const mock = await open((c) => (c.path === '/api/export/batches/9/re-export' ? { json: { ...ok, batchId: 9 } } : undefined));
    const row = screen.getByRole('row', { name: /payments-9\.csv/ });
    expect(within(row).getByText('published')).toBeInTheDocument();
    expect(screen.getByText(/uses the profile the batch was written with/i)).toBeInTheDocument();
    await userEvent.click(within(row).getByRole('button', { name: 'Re-export batch 9' }));
    const dialog = screen.getByRole('alertdialog');
    expect(dialog).toHaveTextContent(/second file/i);
    expect(dialog).toHaveTextContent(/import it again/i);
    expect(mock.mutating()).toHaveLength(0);
    await userEvent.click(within(dialog).getByRole('button', { name: 'Re-export now' }));
    await waitFor(() => expect(mock.mutating()).toHaveLength(1));
    expect(mock.mutating()[0].body).toEqual({});
    expect(mock.mutating()[0].headers['x-requested-with']).toBe('XMLHttpRequest');
  });

  it('re_export_sends_the_chosen_profile_only_when_the_user_opts_in', async () => {
    const mock = await open((c) => (c.path === '/api/export/batches/9/re-export' ? { json: { ...ok, batchId: 9 } } : undefined));
    await userEvent.selectOptions(screen.getByLabelText('Output profile'), 'ERP XLSX');
    await userEvent.click(within(screen.getByRole('row', { name: /payments-9\.csv/ })).getByRole('button', { name: 'Re-export batch 9' }));
    const dialog = screen.getByRole('alertdialog');
    await userEvent.click(within(dialog).getByLabelText(/use the profile chosen above/i));
    await userEvent.click(within(dialog).getByRole('button', { name: 'Re-export now' }));
    await waitFor(() => expect(mock.mutating()).toHaveLength(1));
    expect(mock.mutating()[0].body).toEqual({ outputProfileId: 6 });
  });

  it('force_is_offered_only_after_file_maybe_delivered_and_with_a_strong_warning', async () => {
    let forced = false;
    const mock = await open((c) => {
      if (c.path !== '/api/export/batches/9/re-export') return undefined;
      if ((c.body as { force?: boolean }).force) {
        forced = true;
        return { json: { ...ok, batchId: 9 } };
      }
      return { status: 409, json: { error: 'the file of batch 9 is missing and may already have been delivered', code: 'FILE_MAYBE_DELIVERED' } };
    });
    const trigger = () => within(screen.getByRole('row', { name: /payments-9\.csv/ })).getByRole('button', { name: 'Re-export batch 9' });
    await userEvent.click(trigger());
    expect(within(screen.getByRole('alertdialog')).queryByLabelText(/force/i)).toBeNull();
    await userEvent.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: 'Re-export now' }));
    expect(await screen.findByText(/may already have been delivered/i, { selector: 'span' })).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    await userEvent.click(trigger());
    const dialog = screen.getByRole('alertdialog');
    expect(within(dialog).getByText(/check the erp first/i)).toBeInTheDocument();
    await userEvent.click(within(dialog).getByLabelText(/force/i));
    await userEvent.click(within(dialog).getByRole('button', { name: 'Re-export now' }));
    await waitFor(() => expect(forced).toBe(true));
    expect(mock.mutating()[1].body).toEqual({ force: true });
  });
});
