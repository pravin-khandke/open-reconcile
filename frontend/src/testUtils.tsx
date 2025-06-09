import { render } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { vi } from 'vitest';
import { App } from './App';
import type { PaymentDetail, QueuePage, QueueRow, Allocation, Proposal } from './types';

export interface Call {
  method: string;
  path: string;
  headers: Record<string, string>;
  body: unknown;
  /** Set when the request body was multipart. */
  form?: FormData;
}

export interface Reply {
  status?: number;
  json?: unknown;
  /** A raw text body (used instead of json). */
  text?: string;
  headers?: Record<string, string>;
  /** The answer is held back until this resolves, to test what the page shows while a request is in flight. */
  wait?: Promise<unknown>;
}

export type Handler = (call: Call) => Reply | undefined;

export interface Mock {
  calls: Call[];
  mutating: () => Call[];
}

/** Replaces fetch with a handler. An unhandled request fails the test loudly. */
export function mockFetch(handler: Handler): Mock {
  const calls: Call[] = [];
  const fn = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const headers: Record<string, string> = {};
    new Headers(init?.headers).forEach((v, k) => {
      headers[k.toLowerCase()] = v;
    });
    const call: Call = {
      method: (init?.method ?? 'GET').toUpperCase(),
      path: String(input),
      headers,
      body: typeof init?.body === 'string' ? JSON.parse(init.body) : undefined,
      form: init?.body instanceof FormData ? init.body : undefined,
    };
    calls.push(call);
    if (call.method === 'GET' && call.path === '/api/me') {
      const r = handler(call);
      if (r) return toResponse(r);
      return toResponse({ json: { username: 'rita', role: 'REVIEWER' } });
    }
    const reply = handler(call);
    if (!reply) throw new Error(`unhandled request ${call.method} ${call.path}`);
    if (reply.wait) await reply.wait;
    return toResponse(reply);
  });
  vi.stubGlobal('fetch', fn);
  return { calls, mutating: () => calls.filter((c) => c.method !== 'GET') };
}

function toResponse(r: Reply): Response {
  const status = r.status ?? 200;
  const body = r.text !== undefined ? r.text : r.json === undefined ? null : JSON.stringify(r.json);
  return new Response(body, { status, headers: { 'Content-Type': 'application/json', ...r.headers } });
}

/** Answers /api/me with an admin. Use as the fall-through of a handler. */
export const ADMIN = { username: 'ada', role: 'ADMIN' };

/** mockFetch for a signed in admin. */
export function adminFetch(handler: Handler): Mock {
  return mockFetch((c) => (c.path === '/api/me' ? { json: ADMIN } : handler(c)));
}

export function renderApp(path: string) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <App />
    </MemoryRouter>,
  );
}

export function allocation(over: Partial<Allocation> = {}): Allocation {
  return {
    paymentId: 7,
    invoiceId: 21,
    invoiceNumber: 'INV-1',
    customerId: 5,
    customerName: 'Acme Traders',
    currency: 'INR',
    invoiceAmount: 100000,
    invoiceRemaining: 100000,
    amount: 100000,
    status: 'PROPOSED',
    ...over,
  };
}

export function proposal(over: Partial<Proposal> = {}): Proposal {
  return {
    id: 90,
    matchCase: 'EXACT',
    difference: 0,
    confidence: 0.95,
    warning: false,
    contested: false,
    edited: false,
    confirmed: false,
    evidence: ['the invoice number appears in the narration'],
    paymentIds: [7],
    allocations: [allocation()],
    allocatedTotal: 100000,
    ...over,
  };
}

export function detail(over: Partial<PaymentDetail> = {}): PaymentDetail {
  return {
    id: 7,
    version: 3,
    source: 'CHECK_OCR',
    status: 'PROPOSED',
    direction: 'CREDIT',
    amount: 100000,
    currency: 'INR',
    date: '2025-03-01',
    payer: 'Acme Traders',
    chequeNo: '000123',
    utr: null,
    reference: null,
    narration: null,
    proposable: true,
    needsManualEntry: false,
    returnEntry: false,
    sourcePage: 1,
    imageUrl: '/api/review/payments/7/image',
    lowConfidenceFields: [],
    manuallyCorrectedFields: [],
    confidence: { amount: 0.98, payer: 0.93 },
    proposal: proposal(),
    warnings: [],
    approvedBy: null,
    approvedAt: null,
    unmatchedByDecision: false,
    unmatchedReason: null,
    ...over,
  };
}

export function queuePage(content: QueuePage['content'] = []): QueuePage {
  return { content, page: 0, size: 20, totalElements: content.length, totalPages: content.length ? 1 : 0 };
}

export function queueRow(over: Partial<QueueRow> = {}): QueueRow {
  return {
    id: 1,
    payer: 'Acme Traders',
    amount: 125000.5,
    currency: 'INR',
    date: '2025-03-01',
    status: 'PROPOSED',
    needsManualEntry: false,
    lowConfidenceCount: 2,
    matchCase: 'EXACT',
    confidence: 0.87,
    ...over,
  };
}
