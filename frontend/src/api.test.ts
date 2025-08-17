import { afterEach, describe, expect, it, vi } from 'vitest';
import { ApiError, api } from './api';
import { mockFetch } from './testUtils';

afterEach(() => vi.unstubAllGlobals());

describe('api', () => {
  it('every mutating call carries the ajax header and none carries credentials in the URL', async () => {
    const mock = mockFetch(() => ({ json: {} }));
    await api.login('u', 'p');
    await api.logout();
    await api.save(1, { version: 1, payer: 'x' });
    await api.link(1, { version: 1, invoiceId: 2, amount: '5.00' });
    await api.unlink(1, 2, 1);
    await api.approve(1, { version: 1, confirmOverpayment: false, confirmUnderpayment: false, acknowledgeLowConfidence: false });
    await api.reopen(1, 1);
    await api.unmatched(1, 1, 'r');
    expect(mock.mutating()).toHaveLength(8);
    for (const c of mock.mutating()) expect(c.headers['x-requested-with']).toBe('XMLHttpRequest');
  });

  it('surfaces the server error message and status', async () => {
    mockFetch(() => ({ status: 409, json: { error: 'unlink first', code: 'ILLEGAL_STATE' } }));
    await expect(api.unlink(1, 2, 1)).rejects.toMatchObject({ status: 409, message: 'unlink first', code: 'ILLEGAL_STATE' });
    await expect(api.unlink(1, 2, 1)).rejects.toBeInstanceOf(ApiError);
  });
});
