import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { allocation, detail, mockFetch, proposal, queuePage, queueRow, renderApp } from '../testUtils';

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

function serve(d: ReturnType<typeof detail>) {
  return mockFetch((c) => {
    if (c.method === 'GET' && c.path === '/api/review/payments/7') return { json: d };
    return undefined;
  });
}

describe('ReviewDetail', () => {
  it('low_confidence_field_is_highlighted', async () => {
    serve(detail({ lowConfidenceFields: ['amount'], confidence: { amount: 0.62, payer: 0.93 } }));
    renderApp('/payments/7');
    const amount = await screen.findByLabelText(/^Amount/);
    const field = amount.closest('.field');
    expect(field).toHaveClass('low-confidence');
    expect(within(field as HTMLElement).getByText(/low confidence/i)).toBeInTheDocument();
    expect(within(field as HTMLElement).getByText(/62%/)).toBeInTheDocument();
    const payer = screen.getByLabelText(/^Payer/).closest('.field');
    expect(payer).not.toHaveClass('low-confidence');
  });

  it('unlink_calls_api_and_updates_list', async () => {
    const two = proposal({
      matchCase: 'SPLIT',
      allocations: [
        allocation(),
        allocation({ invoiceId: 22, invoiceNumber: 'INV-2', amount: 50000, invoiceAmount: 50000, invoiceRemaining: 50000 }),
      ],
      allocatedTotal: 150000,
      difference: 0,
    });
    const one = proposal({ matchCase: 'SPLIT', allocations: [allocation()], allocatedTotal: 100000 });
    const mock = mockFetch((c) => {
      if (c.method === 'GET' && c.path === '/api/review/payments/7') return { json: detail({ amount: 150000, proposal: two }) };
      if (c.method === 'DELETE' && c.path === '/api/review/payments/7/links/22?version=3') {
        return { json: detail({ version: 4, amount: 150000, proposal: one }) };
      }
      return undefined;
    });
    renderApp('/payments/7');
    expect(await screen.findByText('INV-2')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: /unlink INV-2/i }));
    await waitFor(() => expect(screen.queryByText('INV-2')).not.toBeInTheDocument());
    expect(screen.getByText('INV-1')).toBeInTheDocument();
    const del = mock.mutating()[0];
    expect(del.method).toBe('DELETE');
    expect(del.headers['x-requested-with']).toBe('XMLHttpRequest');
  });

  it('approve_disabled_until_difference_confirmed', async () => {
    serve(
      detail({
        amount: 101250,
        proposal: proposal({ matchCase: 'OVERPAYMENT', difference: 1250, allocatedTotal: 100000 }),
      }),
    );
    renderApp('/payments/7');
    const approve = await screen.findByRole('button', { name: 'Approve' });
    expect(approve).toBeDisabled();
    await userEvent.click(screen.getByLabelText(/confirm the overpayment/i));
    expect(approve).toBeEnabled();
  });

  it('difference_banner_shows_case_and_amount', async () => {
    serve(detail({ amount: 101250, proposal: proposal({ matchCase: 'OVERPAYMENT', difference: 1250, allocatedTotal: 100000 }) }));
    renderApp('/payments/7');
    const banner = await screen.findByRole('region', { name: /difference/i });
    expect(within(banner).getByText(/OVERPAYMENT/)).toBeInTheDocument();
    expect(within(banner).getByText('Overpaid by ₹1,250.00')).toBeInTheDocument();
  });

  it('banner_wording_for_short_split_and_multi_payment', async () => {
    serve(detail({ proposal: proposal({ matchCase: 'UNDERPAYMENT', difference: -300.5 }) }));
    const first = renderApp('/payments/7');
    expect(await screen.findByText('Short by ₹300.50')).toBeInTheDocument();
    first.unmount();

    const split = proposal({
      matchCase: 'SPLIT',
      allocations: [allocation(), allocation({ invoiceId: 22, invoiceNumber: 'INV-2' }), allocation({ invoiceId: 23, invoiceNumber: 'INV-3' })],
    });
    serve(detail({ proposal: split }));
    const second = renderApp('/payments/7');
    expect(await screen.findByText('Split across 3 invoices')).toBeInTheDocument();
    second.unmount();

    serve(detail({ proposal: proposal({ matchCase: 'MULTI_PAYMENT', paymentIds: [7, 8] }) }));
    renderApp('/payments/7');
    expect(await screen.findByText('Part of a multi-payment match with 2 payments')).toBeInTheDocument();
    expect(screen.getByText(/link and unlink are not available/i)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /^Link invoice$/ })).not.toBeInTheDocument();
  });

  it('save_sends_the_version_and_a_409_shows_the_conflict_and_reloads', async () => {
    let gets = 0;
    const mock = mockFetch((c) => {
      if (c.method === 'GET' && c.path === '/api/review/payments/7') {
        gets += 1;
        return { json: detail({ version: gets === 1 ? 3 : 5, payer: gets === 1 ? 'Acme Traders' : 'Acme Ltd' }) };
      }
      if (c.method === 'PUT') return { status: 409, json: { error: 'the payment was changed, reload it', code: 'CHANGED' } };
      return undefined;
    });
    renderApp('/payments/7');
    const payer = await screen.findByLabelText(/^Payer/);
    await userEvent.clear(payer);
    await userEvent.type(payer, 'Acme Limited');
    await userEvent.click(screen.getByRole('button', { name: 'Save changes' }));
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent(/changed by someone else/i);
    await waitFor(() => expect(screen.getByLabelText(/^Payer/)).toHaveValue('Acme Ltd'));
    const put = mock.mutating()[0];
    expect(put.body).toEqual({ version: 3, payer: 'Acme Limited' });
    expect(put.headers['x-requested-with']).toBe('XMLHttpRequest');
  });

  it('approve_sends_version_and_confirmations_in_the_body', async () => {
    const mock = mockFetch((c) => {
      if (c.method === 'GET' && c.path === '/api/review/payments/7') {
        return {
          json: detail({
            amount: 101250,
            lowConfidenceFields: ['payer'],
            proposal: proposal({ matchCase: 'OVERPAYMENT', difference: 1250, allocatedTotal: 100000 }),
          }),
        };
      }
      if (c.method === 'POST' && c.path === '/api/review/payments/7/approve') {
        return { json: detail({ version: 4, status: 'APPROVED' }) };
      }
      return undefined;
    });
    renderApp('/payments/7');
    const approve = await screen.findByRole('button', { name: 'Approve' });
    await userEvent.click(screen.getByLabelText(/confirm the overpayment/i));
    expect(approve).toBeDisabled();
    await userEvent.click(screen.getByLabelText(/checked the low confidence fields: payer/i));
    expect(approve).toBeEnabled();
    await userEvent.click(approve);
    await waitFor(() => expect(mock.mutating()).toHaveLength(1));
    expect(mock.mutating()[0].body).toEqual({
      version: 3,
      confirmOverpayment: true,
      confirmUnderpayment: false,
      acknowledgeLowConfidence: true,
    });
    expect(mock.mutating()[0].headers['x-requested-with']).toBe('XMLHttpRequest');
    expect(await screen.findByRole('button', { name: 'Reopen' })).toBeInTheDocument();
  });

  it('reopen_is_hidden_for_exported_payments', async () => {
    serve(detail({ status: 'EXPORTED', proposal: proposal({ confirmed: true }) }));
    renderApp('/payments/7');
    await screen.findByText(/EXPORTED/);
    expect(screen.queryByRole('button', { name: 'Reopen' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Approve' })).not.toBeInTheDocument();
  });

  it('untrusted_payer_text_is_rendered_as_text_not_markup', async () => {
    const evil = '<img src=x onerror=alert(1)>';
    serve(detail({ payer: evil, narration: evil, proposal: proposal({ evidence: [evil] }) }));
    const { container } = renderApp('/payments/7');
    await screen.findByLabelText(/^Payer/);
    expect(screen.getByLabelText(/^Payer/)).toHaveValue(evil);
    expect(screen.getByText(evil)).toBeInTheDocument();
    expect(container.querySelector('img[src="x"]')).toBeNull();
  });

  it('approve_is_disabled_for_manual_entry_payments', async () => {
    serve(detail({ needsManualEntry: true, amount: null, date: null, direction: 'UNKNOWN', proposal: null, warnings: ['the amount or date could not be read from the check'] }));
    renderApp('/payments/7');
    const approve = await screen.findByRole('button', { name: 'Approve' });
    expect(approve).toBeDisabled();
    expect(screen.getByText(/needs manual entry/i)).toBeInTheDocument();
  });

  it('shows_a_message_when_the_image_is_not_available', async () => {
    serve(detail());
    renderApp('/payments/7');
    const img = await screen.findByRole('img', { name: /check image/i });
    expect(img).toHaveAttribute('src', '/api/review/payments/7/image');
    fireEvent.error(img);
    expect(await screen.findByText('image not available')).toBeInTheDocument();
  });

  it('mark_unmatched_asks_first_and_sends_the_reason', async () => {
    vi.spyOn(window, 'confirm').mockReturnValue(true);
    const mock = mockFetch((c) => {
      if (c.method === 'GET' && c.path === '/api/review/payments/7') return { json: detail() };
      if (c.method === 'POST' && c.path === '/api/review/payments/7/unmatched') return { json: detail({ version: 4, status: 'UNMATCHED', unmatchedByDecision: true, proposal: null }) };
      return undefined;
    });
    renderApp('/payments/7');
    await userEvent.type(await screen.findByLabelText(/reason/i), 'unknown payer');
    await userEvent.click(screen.getByRole('button', { name: 'Mark unmatched' }));
    await waitFor(() => expect(mock.mutating()).toHaveLength(1));
    expect(mock.mutating()[0].body).toEqual({ version: 3, reason: 'unknown payer' });
  });

  it('skip_goes_to_the_next_payment_in_the_queue_without_changing_anything', async () => {
    const mock = mockFetch((c) => {
      if (c.method === 'GET' && c.path === '/api/review/payments/7') return { json: detail() };
      if (c.method === 'GET' && c.path === '/api/review/payments/8') return { json: detail({ id: 8, payer: 'Next Payer', imageUrl: null }) };
      if (c.method === 'GET' && c.path.startsWith('/api/review/queue')) {
        const row = (id: number) => queueRow({ id });
        return { json: queuePage([row(7), row(8)]) };
      }
      return undefined;
    });
    renderApp('/payments/7');
    await userEvent.click(await screen.findByRole('button', { name: 'Skip' }));
    await waitFor(() => expect(screen.getByLabelText(/^Payer/)).toHaveValue('Next Payer'));
    expect(mock.mutating()).toHaveLength(0);
  });

  it('401_redirects_to_the_login_screen', async () => {
    mockFetch((c) => {
      if (c.method === 'GET' && c.path === '/api/review/payments/7') return { status: 401, json: { error: 'unauthorized' } };
      return undefined;
    });
    renderApp('/payments/7');
    expect(await screen.findByRole('button', { name: 'Sign in' })).toBeInTheDocument();
  });
});
