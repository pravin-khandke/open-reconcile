import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { mockFetch, queuePage, queueRow, renderApp } from '../testUtils';

afterEach(() => vi.unstubAllGlobals());

const row = queueRow;

describe('ReviewQueue', () => {
  it('lists_rows_with_lakh_grouping_for_inr_and_us_grouping_for_usd', async () => {
    mockFetch((c) => {
      if (c.path.startsWith('/api/review/queue')) {
        return { json: queuePage([row(), row({ id: 2, payer: 'Globex', amount: 1234567.5, currency: 'USD', needsManualEntry: true, lowConfidenceCount: 0 })]) };
      }
      return undefined;
    });
    renderApp('/');
    expect(await screen.findByText('₹1,25,000.50')).toBeInTheDocument();
    expect(screen.getByText('$1,234,567.50')).toBeInTheDocument();
    expect(screen.getAllByText('87%')).toHaveLength(2);
    expect(screen.getByText(/needs manual entry/i)).toBeInTheDocument();
    expect(screen.getByText(/2 low confidence/i)).toBeInTheDocument();
  });

  it('status_filter_calls_the_api_with_the_status', async () => {
    const mock = mockFetch((c) => (c.path.startsWith('/api/review/queue') ? { json: queuePage([]) } : undefined));
    renderApp('/');
    await screen.findByText(/nothing to review/i);
    expect(mock.calls.some((c) => c.path.startsWith('/api/review/queue?status=PROPOSED'))).toBe(true);
    await userEvent.selectOptions(screen.getByLabelText('Status'), 'UNMATCHED');
    await waitFor(() => expect(mock.calls.some((c) => c.path.startsWith('/api/review/queue?status=UNMATCHED'))).toBe(true));
  });

  it('shows_an_error_state_with_the_server_message', async () => {
    mockFetch((c) => (c.path.startsWith('/api/review/queue') ? { status: 500, json: { error: 'the request could not be processed' } } : undefined));
    renderApp('/');
    await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('the request could not be processed'));
  });

  it('clicking_a_row_opens_the_detail', async () => {
    mockFetch((c) => {
      if (c.path.startsWith('/api/review/queue')) return { json: queuePage([row({ id: 9 })]) };
      return undefined;
    });
    renderApp('/');
    const link = await screen.findByRole('link', { name: /Acme Traders/ });
    expect(link).toHaveAttribute('href', '/payments/9');
    expect(within(screen.getByRole('table')).getAllByRole('row')).toHaveLength(2);
  });
});
