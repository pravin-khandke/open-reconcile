import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { detail, mockFetch, proposal, renderApp } from '../testUtils';

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

const MICR = '021000021 1234567890 5521';

function initial() {
  return detail({ status: 'NEW', proposal: null, micr: MICR });
}

function linked() {
  return detail({ version: 4, status: 'PROPOSED', micr: MICR, proposal: proposal() });
}

async function linkPayment() {
  renderApp('/payments/7');
  await userEvent.type(await screen.findByLabelText('Invoice id'), '21');
  await userEvent.type(screen.getByLabelText('Allocate amount'), '1000.00');
  await userEvent.click(screen.getByRole('button', { name: 'Link invoice' }));
  return screen.findByRole('region', { name: /payment mapping/i });
}

describe('ReviewDetail mapping prompt', () => {
  it('asks_after_a_manual_link_and_saves_the_selected_alias_and_micr_mappings', async () => {
    const mock = mockFetch((c) => {
      if (c.method === 'GET' && c.path === '/api/review/payments/7') return { json: initial() };
      if (c.method === 'POST' && c.path === '/api/review/payments/7/links') return { json: linked() };
      if (c.method === 'POST' && c.path === '/api/review/payments/7/mappings') {
        return {
          json: {
            paymentId: 7,
            customerId: 5,
            customerName: 'Acme Traders',
            mappings: [{ id: 2, kind: 'MICR', value: MICR, key: 'US:021000021:1234567890' }],
          },
        };
      }
      return undefined;
    });

    const prompt = await linkPayment();
    expect(within(prompt).getByText(/Remember this payment for Acme Traders/i)).toBeInTheDocument();
    const alias = within(prompt).getByLabelText(/Map payer alias/i);
    const micr = within(prompt).getByLabelText(/Map MICR/i);
    expect(alias).toBeChecked();
    expect(micr).toBeChecked();

    await userEvent.click(alias);
    await userEvent.click(within(prompt).getByRole('button', { name: 'Save mapping' }));

    await waitFor(() => expect(mock.mutating()).toHaveLength(2));
    const save = mock.mutating()[1];
    expect(save.path).toBe('/api/review/payments/7/mappings');
    expect(save.headers['x-requested-with']).toBe('XMLHttpRequest');
    expect(save.body).toEqual({ customerId: 5, saveMicr: true, saveAlias: false });
    expect(await screen.findByText(/Mapping saved/i)).toBeInTheDocument();
    expect(screen.getByText(/this MICR/i)).toBeInTheDocument();

    await userEvent.click(screen.getByRole('button', { name: 'Close' }));
    expect(screen.queryByRole('region', { name: /payment mapping/i })).not.toBeInTheDocument();
  });

  it('not_now_dismisses_the_prompt_without_calling_the_mapping_api', async () => {
    const mock = mockFetch((c) => {
      if (c.method === 'GET' && c.path === '/api/review/payments/7') return { json: initial() };
      if (c.method === 'POST' && c.path === '/api/review/payments/7/links') return { json: linked() };
      return undefined;
    });

    const prompt = await linkPayment();
    await userEvent.click(within(prompt).getByRole('button', { name: 'Not now' }));

    expect(screen.queryByRole('region', { name: /payment mapping/i })).not.toBeInTheDocument();
    expect(mock.mutating()).toHaveLength(1);
  });

  it('shows_a_conflict_error_and_keeps_the_prompt_open', async () => {
    mockFetch((c) => {
      if (c.method === 'GET' && c.path === '/api/review/payments/7') return { json: initial() };
      if (c.method === 'POST' && c.path === '/api/review/payments/7/links') return { json: linked() };
      if (c.method === 'POST' && c.path === '/api/review/payments/7/mappings') {
        return {
          status: 409,
          json: { error: 'the payer alias "Acme Traders" is already mapped to another customer', code: 'MAPPING_CONFLICT' },
        };
      }
      return undefined;
    });

    const prompt = await linkPayment();
    await userEvent.click(within(prompt).getByRole('button', { name: 'Save mapping' }));

    expect(await within(prompt).findByRole('alert')).toHaveTextContent(/already mapped to another customer/i);
    expect(screen.getByRole('region', { name: /payment mapping/i })).toBeInTheDocument();
  });
});
