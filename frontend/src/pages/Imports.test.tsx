import { act, cleanup, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { ImportFile, ImportPage } from '../types';
import { adminFetch, mockFetch, renderApp, type Handler } from '../testUtils';

afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

const file = (over: Partial<ImportFile> = {}): ImportFile => ({
  id: 1, originalName: 'bank.csv', sha256: 'abc', kind: 'BANK_STATEMENT', status: 'DONE', message: null,
  createdAt: '2025-05-01T10:00:00Z', finishedAt: '2025-05-01T10:00:05Z', rowsImported: 12, rowsSkipped: 1,
  inputProfileId: null, duplicateOf: null, source: 'UPLOAD', ...over,
});
const page = (content: ImportFile[]): ImportPage => ({ content, page: 0, size: 20, totalElements: content.length, totalPages: 1 });

const listOf = (content: ImportFile[], extra?: Handler): Handler => (c) =>
  extra?.(c) ?? (c.path.startsWith('/api/imports?') && c.method === 'GET' ? { json: page(content) } : undefined);

describe('Imports', () => {
  it('import_page_shows_duplicate_status', async () => {
    mockFetch(listOf([file({ id: 9, originalName: 'again.csv', status: 'DUPLICATE', duplicateOf: 4, rowsImported: null, rowsSkipped: null })]));
    renderApp('/imports');
    const row = await screen.findByRole('row', { name: /again\.csv/ });
    expect(within(row).getByText('DUPLICATE')).toBeInTheDocument();
    expect(within(row).getByText(/this exact file was already imported/i)).toBeInTheDocument();
    expect(within(row).getByText(/import #4/i)).toBeInTheDocument();
  });

  it('shows_row_counts_for_a_finished_import', async () => {
    mockFetch(listOf([file()]));
    renderApp('/imports');
    const row = await screen.findByRole('row', { name: /bank\.csv/ });
    expect(within(row).getByText(/12 imported/)).toBeInTheDocument();
    expect(within(row).getByText(/1 skipped/)).toBeInTheDocument();
  });

  it('failed_message_is_rendered_as_text_not_markup', async () => {
    mockFetch(listOf([file({ status: 'FAILED', message: '<img src=x onerror=alert(1)>bad header' })]));
    renderApp('/imports');
    const row = await screen.findByRole('row', { name: /bank\.csv/ });
    expect(within(row).getByText(/<img src=x onerror=alert\(1\)>bad header/)).toBeInTheDocument();
    expect(row.querySelector('img')).toBeNull();
  });

  it('upload_sends_multipart_with_the_header_and_the_selected_profile', async () => {
    const mock = adminFetch(listOf([], (c) => {
      if (c.path === '/api/imports/profiles') return { json: [{ id: 5, name: 'HDFC', format: 'CSV' }] };
      if (c.method === 'POST') return { status: 202, json: file({ id: 2, originalName: 'new.csv', status: 'QUEUED' }) };
      return undefined;
    }));
    renderApp('/imports');
    await screen.findByRole('option', { name: 'HDFC' });
    await userEvent.selectOptions(screen.getByLabelText(/input profile/i), 'HDFC');
    const input = screen.getByLabelText('File');
    await userEvent.upload(input, new File(['a,b\n1,2'], 'new.csv', { type: 'text/csv' }));
    await userEvent.click(screen.getByRole('button', { name: 'Upload' }));
    await waitFor(() => expect(mock.mutating()).toHaveLength(1));
    const post = mock.mutating()[0];
    expect(post.path).toBe('/api/imports?inputProfileId=5');
    expect(post.headers['x-requested-with']).toBe('XMLHttpRequest');
    expect(post.headers['content-type']).toBeUndefined();
    expect((post.form?.get('file') as File).name).toBe('new.csv');
  });

  it('reviewers_get_the_profile_dropdown_from_the_shared_endpoint_and_never_call_the_admin_api', async () => {
    const mock = mockFetch(listOf([], (c) => (c.path === '/api/imports/profiles' ? { json: [{ id: 5, name: 'HDFC', format: 'CSV' }] } : undefined)));
    renderApp('/imports');
    expect(await screen.findByRole('option', { name: 'HDFC' })).toBeInTheDocument();
    expect(mock.calls.some((c) => c.path.startsWith('/api/admin'))).toBe(false);
  });

  it('a_failed_profile_load_is_a_visible_note_and_the_upload_still_works', async () => {
    mockFetch(listOf([], (c) => (c.path === '/api/imports/profiles' ? { status: 500, json: { error: 'the request could not be processed' } } : undefined)));
    renderApp('/imports');
    expect(await screen.findByText(/could not load the input profiles/i)).toBeInTheDocument();
    expect(screen.getByLabelText('File')).toBeInTheDocument();
  });

  it('upload_adds_the_row_without_loading_the_list_a_second_time', async () => {
    const mock = mockFetch(listOf([], (c) => {
      if (c.path === '/api/imports/profiles') return { json: [] };
      if (c.method === 'POST') return { status: 202, json: file({ id: 2, originalName: 'new.csv', status: 'DONE' }) };
      return undefined;
    }));
    renderApp('/imports');
    await userEvent.upload(await screen.findByLabelText('File'), new File(['x'], 'new.csv'));
    await userEvent.click(screen.getByRole('button', { name: 'Upload' }));
    expect(await screen.findByRole('row', { name: /new\.csv/ })).toBeInTheDocument();
    expect(mock.calls.filter((c) => c.path.startsWith('/api/imports?') && c.method === 'GET')).toHaveLength(1);
  });

  it('upload_error_message_is_surfaced', async () => {
    mockFetch(listOf([], (c) => (c.method === 'POST' ? { status: 400, json: { error: 'unsupported file type' } } : undefined)));
    renderApp('/imports');
    await userEvent.upload(await screen.findByLabelText('File'), new File(['x'], 'x.bin'));
    await userEvent.click(screen.getByRole('button', { name: 'Upload' }));
    expect(await screen.findByText('unsupported file type')).toBeInTheDocument();
  });

  describe('polling', () => {
    const setup = (statuses: ImportFile['status'][], fail = false) => {
      let i = 0;
      return mockFetch(listOf([file({ id: 3, status: 'QUEUED', rowsImported: null, rowsSkipped: null })], (c) => {
        if (c.path === '/api/imports/3') {
          if (fail) return { status: 500, json: { error: 'boom' } };
          const s = statuses[Math.min(i++, statuses.length - 1)];
          return { json: file({ id: 3, status: s }) };
        }
        return undefined;
      }));
    };
    const polls = (m: ReturnType<typeof setup>) => m.calls.filter((c) => c.path === '/api/imports/3').length;

    it('polls_every_three_seconds_and_stops_when_no_job_is_active', async () => {
      vi.useFakeTimers();
      const mock = setup(['RUNNING', 'DONE']);
      renderApp('/imports');
      await act(() => vi.advanceTimersByTimeAsync(0));
      expect(polls(mock)).toBe(0);
      await act(() => vi.advanceTimersByTimeAsync(3000));
      expect(polls(mock)).toBe(1);
      await act(() => vi.advanceTimersByTimeAsync(3000));
      expect(polls(mock)).toBe(2);
      expect(screen.getByText('DONE')).toBeInTheDocument();
      await act(() => vi.advanceTimersByTimeAsync(30000));
      expect(polls(mock)).toBe(2);
      expect(vi.getTimerCount()).toBe(0);
    });

    it('clears_its_timer_on_unmount', async () => {
      vi.useFakeTimers();
      const mock = setup(['RUNNING']);
      renderApp('/imports');
      await act(() => vi.advanceTimersByTimeAsync(0));
      expect(vi.getTimerCount()).toBeGreaterThan(0);
      cleanup();
      expect(vi.getTimerCount()).toBe(0);
      await act(() => vi.advanceTimersByTimeAsync(20000));
      expect(polls(mock)).toBe(0);
    });

    it('backs_off_after_a_failed_poll', async () => {
      vi.useFakeTimers();
      const mock = setup([], true);
      renderApp('/imports');
      await act(() => vi.advanceTimersByTimeAsync(0));
      await act(() => vi.advanceTimersByTimeAsync(3000));
      expect(polls(mock)).toBe(1);
      await act(() => vi.advanceTimersByTimeAsync(3000));
      expect(polls(mock)).toBe(1);
      await act(() => vi.advanceTimersByTimeAsync(3000));
      expect(polls(mock)).toBe(2);
    });
  });
});
