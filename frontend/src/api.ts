import type { ApproveRequest, EditRequest, LinkRequest, PaymentDetail, QueuePage, Status, User } from './types';

/** An error answer from the server. The message is the server's own `error` text. */
export class ApiError extends Error {
  constructor(
    public readonly status: number,
    message: string,
    public readonly code?: string,
  ) {
    super(message);
    this.name = 'ApiError';
  }
}

let unauthorizedHandler: (() => void) | null = null;

/** Called when any call other than login gets a 401 (the session ended). */
export function setUnauthorizedHandler(handler: (() => void) | null): void {
  unauthorizedHandler = handler;
}

interface Options {
  body?: unknown;
  /** A 401 on login means bad credentials, not an ended session. */
  skipUnauthorizedHandler?: boolean;
}

async function request<T>(method: string, path: string, options: Options = {}): Promise<T> {
  const headers: Record<string, string> = { Accept: 'application/json' };
  if (method !== 'GET') headers['X-Requested-With'] = 'XMLHttpRequest';
  let body: string | undefined;
  if (options.body !== undefined) {
    headers['Content-Type'] = 'application/json';
    body = JSON.stringify(options.body);
  }
  let res: Response;
  try {
    res = await fetch(path, { method, headers, body, credentials: 'same-origin' });
  } catch {
    throw new ApiError(0, 'could not reach the server');
  }
  const text = await res.text();
  let json: unknown;
  if (text) {
    try {
      json = JSON.parse(text);
    } catch {
      json = undefined;
    }
  }
  if (!res.ok) {
    if (res.status === 401 && !options.skipUnauthorizedHandler) unauthorizedHandler?.();
    const err = (json ?? {}) as { error?: string; message?: string; code?: string };
    throw new ApiError(res.status, err.error ?? err.message ?? `request failed (${res.status})`, err.code);
  }
  return json as T;
}

const payment = (id: number) => `/api/review/payments/${id}`;

export const api = {
  login: (username: string, password: string) =>
    request<User>('POST', '/api/login', { body: { username, password }, skipUnauthorizedHandler: true }),
  logout: () => request<unknown>('POST', '/api/logout'),
  me: () => request<User>('GET', '/api/me', { skipUnauthorizedHandler: true }),
  queue: (status: Status, page = 0, size = 20) =>
    request<QueuePage>('GET', `/api/review/queue?status=${encodeURIComponent(status)}&page=${page}&size=${size}`),
  detail: (id: number) => request<PaymentDetail>('GET', payment(id)),
  save: (id: number, edit: EditRequest) => request<PaymentDetail>('PUT', payment(id), { body: edit }),
  link: (id: number, link: LinkRequest) => request<PaymentDetail>('POST', `${payment(id)}/links`, { body: link }),
  unlink: (id: number, invoiceId: number, version: number) =>
    request<PaymentDetail>('DELETE', `${payment(id)}/links/${invoiceId}?version=${version}`),
  approve: (id: number, approve: ApproveRequest) =>
    request<PaymentDetail>('POST', `${payment(id)}/approve`, { body: approve }),
  reopen: (id: number, version: number) => request<PaymentDetail>('POST', `${payment(id)}/reopen`, { body: { version } }),
  unmatched: (id: number, version: number, reason: string) =>
    request<PaymentDetail>('POST', `${payment(id)}/unmatched`, { body: reason ? { version, reason } : { version } }),
};
