import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { mockFetch, renderApp, type Call } from '../testUtils';
import type { AuditFinding, AuditRun, HistoryPage, MatchHistoryRow } from '../types';

afterEach(() => vi.unstubAllGlobals());

async function waitForFinding(code: string) {
  const table = await screen.findByRole('table', { name: 'Audit findings' });
  return within(table).getByText(code);
}

const RULES = [
  { code: 'AMOUNT_MISMATCH', title: 'Payment and allocations differ' },
  { code: 'CURRENCY_MISMATCH', title: 'Payment and invoice currencies differ' },
  { code: 'DUPLICATE_PAYMENT', title: 'Possible duplicate payment matched twice' },
];

const HISTORY_ROW: MatchHistoryRow = {
  id: 31,
  proposalId: 12,
  event: 'APPROVED',
  matchCase: 'EXACT',
  confidence: 0.95,
  difference: 0,
  totalPayment: 100,
  totalAllocated: 100,
  currency: 'USD',
  actor: 'rita',
  source: 'REVIEWER',
  occurredAt: '2025-02-01T10:00:00Z',
  paymentIds: [7],
  invoiceIds: [21],
};

function historyPage(rows: MatchHistoryRow[] = [HISTORY_ROW]): HistoryPage {
  return { content: rows, page: 0, size: 25, totalElements: rows.length, totalPages: rows.length ? 1 : 0 };
}

function finding(over: Partial<AuditFinding> = {}): AuditFinding {
  return {
    id: 5,
    runId: 3,
    source: 'DETERMINISTIC',
    ruleCode: 'CURRENCY_MISMATCH',
    severity: 'CRITICAL',
    historyId: 31,
    proposalId: 12,
    paymentId: 7,
    invoiceId: 21,
    title: 'Payment and invoice currencies differ',
    detail: 'payment 7 is in INR but invoice INV-1 is in USD',
    evidence: { paymentCurrency: 'INR', invoiceCurrency: 'USD' },
    status: 'OPEN',
    timesSeen: 1,
    createdAt: '2025-02-01T10:05:00Z',
    lastSeenAt: '2025-02-01T10:05:00Z',
    resolvedBy: null,
    resolvedAt: null,
    resolutionNote: null,
    ...over,
  };
}

const RUN: AuditRun = {
  id: 3,
  triggerType: 'MANUAL',
  requestedBy: 'rita',
  startedAt: '2025-02-01T10:04:00Z',
  finishedAt: '2025-02-01T10:05:00Z',
  recordsScanned: 4,
  deterministicFindings: 1,
  aiFindings: 0,
  aiStatus: 'DISABLED',
  aiModel: null,
  aiMessage: 'AI audit is switched off in the settings',
};

interface World {
  findings: AuditFinding[];
  runs: AuditRun[];
  history: MatchHistoryRow[];
  runError?: string;
}

function server(world: World): { mock: ReturnType<typeof mockFetch> } {
  const mock = mockFetch((c: Call) => {
    const url = new URL(c.path, 'http://localhost');
    if (c.method === 'GET' && url.pathname === '/api/audit/findings') {
      const status = url.searchParams.get('status');
      const rows = status ? world.findings.filter((f) => f.status === status) : world.findings;
      return { json: { content: rows, page: 0, size: 50, totalElements: rows.length, totalPages: rows.length ? 1 : 0 } };
    }
    if (c.method === 'GET' && url.pathname === '/api/audit/history') return { json: historyPage(world.history) };
    if (c.method === 'GET' && url.pathname === '/api/audit/runs') {
      const rows = world.runs;
      return { json: { content: rows, page: 0, size: 1, totalElements: rows.length, totalPages: rows.length ? 1 : 0 } };
    }
    if (c.method === 'GET' && url.pathname === '/api/audit/rules') return { json: RULES };
    if (c.method === 'POST' && url.pathname === '/api/audit/runs') {
      if (world.runError) return { status: 500, json: { error: world.runError } };
      const run: AuditRun = { ...RUN, id: 4, recordsScanned: 5, deterministicFindings: world.findings.filter((f) => f.status === 'OPEN').length };
      world.runs = [run, ...world.runs];
      return { json: { run, findings: world.findings.filter((f) => f.status === 'OPEN') } };
    }
    const action = /^\/api\/audit\/findings\/(\d+)\/(acknowledge|dismiss)$/.exec(url.pathname);
    if (c.method === 'POST' && action) {
      const id = Number(action[1]);
      const status = action[2] === 'acknowledge' ? 'ACKNOWLEDGED' : 'DISMISSED';
      world.findings = world.findings.map((f) => (f.id === id
        ? { ...f, status, resolvedBy: 'rita', resolvedAt: '2025-02-01T11:00:00Z', resolutionNote: (c.body as { note?: string } | undefined)?.note ?? null }
        : f));
      return { json: world.findings.find((f) => f.id === id) };
    }
    return undefined;
  });
  return { mock };
}

describe('Audit page', () => {
  it('shows the latest run, findings, history and the deterministic rules', async () => {
    server({ findings: [finding()], runs: [RUN], history: [HISTORY_ROW] });
    renderApp('/audit');

    expect(await screen.findByRole('heading', { name: 'Match audit' })).toBeInTheDocument();
    expect(await waitForFinding('CURRENCY_MISMATCH')).toBeInTheDocument();
    expect(screen.getAllByText(/Deterministic rule/).length).toBeGreaterThan(0);
    expect(screen.getByRole('link', { name: 'Payment 7' })).toHaveAttribute('href', '/payments/7');
    expect(screen.getByText('APPROVED')).toBeInTheDocument();
    expect(screen.getByText(/Paid 100 USD/)).toBeInTheDocument();
    const summary = screen.getByLabelText('Latest audit run');
    expect(summary).toHaveTextContent('DISABLED');
    expect(summary).toHaveTextContent('1 deterministic, 0 AI');
    const summaryLine = screen.getByText(/3 rule\(s\) run without AI/);
    expect(summaryLine).toBeInTheDocument();
    const rulesDetails = summaryLine.closest('details')!;
    expect(rulesDetails).toHaveTextContent('CURRENCY_MISMATCH');
    expect(rulesDetails).toHaveTextContent('Payment and invoice currencies differ');
  });

  it('running the audit sends the ajax header and shows the new run', async () => {
    const world: World = { findings: [finding()], runs: [RUN], history: [HISTORY_ROW] };
    const { mock } = server(world);
    renderApp('/audit');
    await waitForFinding('CURRENCY_MISMATCH');

    await userEvent.click(screen.getByRole('button', { name: 'Run audit' }));

    await waitFor(() => expect(mock.mutating()).toHaveLength(1));
    const call = mock.mutating()[0];
    expect(call.method).toBe('POST');
    expect(call.path).toBe('/api/audit/runs');
    expect(call.headers['x-requested-with']).toBe('XMLHttpRequest');
    expect(call.body).toEqual({});
    expect(await screen.findByText(/Audit run 4 finished: 5 match record\(s\) checked/)).toBeInTheDocument();
    expect(within(screen.getByLabelText('Latest audit run')).getByText(/4 by rita/)).toBeInTheDocument();
  });

  it('acknowledging a finding updates it and removes it from the open list', async () => {
    const world: World = { findings: [finding()], runs: [RUN], history: [HISTORY_ROW] };
    const { mock } = server(world);
    renderApp('/audit');
    await waitForFinding('CURRENCY_MISMATCH');

    await userEvent.click(screen.getByRole('button', { name: 'Acknowledge' }));

    await waitFor(() => expect(mock.mutating()).toHaveLength(1));
    expect(mock.mutating()[0].path).toBe('/api/audit/findings/5/acknowledge');
    expect(mock.mutating()[0].body).toEqual({});
    expect(await screen.findByText('Finding 5 acknowledged.')).toBeInTheDocument();
    expect(await screen.findByText('No findings for this filter.')).toBeInTheDocument();
  });

  it('dismissing an AI finding sends it to dismiss and shows the AI source', async () => {
    const ai = finding({ id: 9, source: 'AI', ruleCode: 'AI_ODD_AMOUNT', severity: 'WARNING', title: 'Odd amount', detail: 'model says odd' });
    const world: World = { findings: [ai], runs: [{ ...RUN, aiStatus: 'DONE', aiModel: 'test-model', aiFindings: 1 }], history: [HISTORY_ROW] };
    const { mock } = server(world);
    renderApp('/audit');
    expect(await screen.findByText('AI_ODD_AMOUNT')).toBeInTheDocument();
    const findingsTable = await screen.findByRole('table', { name: 'Audit findings' });
    expect(within(findingsTable).getByText('AI audit')).toBeInTheDocument();
    expect(within(screen.getByLabelText('Latest audit run')).getByText(/DONE \(test-model\)/)).toBeInTheDocument();

    await userEvent.click(screen.getByRole('button', { name: 'Dismiss' }));
    await waitFor(() => expect(mock.mutating()).toHaveLength(1));
    expect(mock.mutating()[0].path).toBe('/api/audit/findings/9/dismiss');
    expect(await screen.findByText('Finding 9 dismissed.')).toBeInTheDocument();
  });

  it('the status filter reloads findings including resolved ones', async () => {
    const acknowledged = finding({ id: 6, status: 'ACKNOWLEDGED', resolvedBy: 'alice', resolvedAt: '2025-02-01T11:00:00Z', resolutionNote: 'checked' });
    const { mock } = server({ findings: [finding(), acknowledged], runs: [RUN], history: [HISTORY_ROW] });
    renderApp('/audit');
    await waitForFinding('CURRENCY_MISMATCH');

    await userEvent.selectOptions(screen.getByLabelText('Show findings'), 'All');

    expect(await screen.findByText(/Note: checked/)).toBeInTheDocument();
    await waitFor(() => expect(mock.calls.some((c) => c.method === 'GET'
      && c.path.startsWith('/api/audit/findings?page=0&size=50'))).toBe(true));
    expect(screen.getByRole('button', { name: 'Acknowledge' })).toBeInTheDocument();
    expect(screen.queryAllByRole('button', { name: 'Dismiss' })).toHaveLength(1);
  });

  it('shows a clear message when a finding action fails', async () => {
    mockFetch((c) => {
      const url = new URL(c.path, 'http://localhost');
      if (c.method === 'GET' && url.pathname === '/api/audit/findings') {
        return { json: { content: [finding()], page: 0, size: 50, totalElements: 1, totalPages: 1 } };
      }
      if (c.method === 'GET' && url.pathname === '/api/audit/history') return { json: historyPage() };
      if (c.method === 'GET' && url.pathname === '/api/audit/runs') {
        return { json: { content: [RUN], page: 0, size: 1, totalElements: 1, totalPages: 1 } };
      }
      if (c.method === 'GET' && url.pathname === '/api/audit/rules') return { json: RULES };
      if (c.method === 'POST' && url.pathname === '/api/audit/findings/5/acknowledge') {
        return { status: 409, json: { error: 'audit finding 5 is already dismissed', code: 'ALREADY_RESOLVED' } };
      }
      return undefined;
    });
    renderApp('/audit');
    await waitForFinding('CURRENCY_MISMATCH');
    await userEvent.click(screen.getByRole('button', { name: 'Acknowledge' }));
    expect(await screen.findByText('audit finding 5 is already dismissed')).toBeInTheDocument();
  });

  it('shows an error when the audit run fails', async () => {
    const world: World = { findings: [], runs: [RUN], history: [], runError: 'the audit store is down' };
    server(world);
    renderApp('/audit');
    await screen.findByText(/No findings for this filter/);

    await userEvent.click(screen.getByRole('button', { name: 'Run audit' }));
    expect(await screen.findByText('the audit store is down')).toBeInTheDocument();
  });

  it('shows an error when loading the page fails', async () => {
    mockFetch((c) => {
      const url = new URL(c.path, 'http://localhost');
      if (c.method === 'GET' && url.pathname === '/api/audit/findings') {
        return { status: 500, json: { error: 'history unavailable' } };
      }
      if (c.method === 'GET' && url.pathname === '/api/audit/history') return { json: historyPage() };
      if (c.method === 'GET' && url.pathname === '/api/audit/runs') {
        return { json: { content: [], page: 0, size: 1, totalElements: 0, totalPages: 0 } };
      }
      if (c.method === 'GET' && url.pathname === '/api/audit/rules') return { json: RULES };
      return undefined;
    });
    renderApp('/audit');
    expect(await screen.findByText('history unavailable')).toBeInTheDocument();
  });

  it('shows empty states when there is no history and no run yet', async () => {
    server({ findings: [], runs: [], history: [] });
    renderApp('/audit');
    expect(await screen.findByText(/No audit has run yet/)).toBeInTheDocument();
    expect(screen.getByText('No match history yet.')).toBeInTheDocument();
    expect(screen.getByText('No findings for this filter.')).toBeInTheDocument();
  });
});
