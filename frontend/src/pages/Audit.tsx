import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { api } from '../api';
import { Alert, Status } from '../components/Alert';
import type { AuditFinding, AuditRun, HistoryPage, RuleInfo } from '../types';

const FILTERS = [
  { value: 'OPEN', label: 'Open' },
  { value: 'ACKNOWLEDGED', label: 'Acknowledged' },
  { value: 'DISMISSED', label: 'Dismissed' },
  { value: 'ALL', label: 'All' },
];

function when(iso: string | null): string {
  if (!iso) return '';
  const d = new Date(iso);
  return Number.isNaN(d.getTime()) ? iso : d.toLocaleString();
}

function money(value: number | null, currency: string | null): string {
  if (value === null || value === undefined) return '';
  return currency ? `${value} ${currency}` : String(value);
}

function sourceLabel(f: AuditFinding): string {
  return f.source === 'AI' ? 'AI audit' : 'Deterministic rule';
}

function severityClass(severity: string): string {
  return `severity severity-${severity.toLowerCase()}`;
}

export function Audit() {
  const [filter, setFilter] = useState('OPEN');
  const [findings, setFindings] = useState<AuditFinding[]>([]);
  const [findingTotal, setFindingTotal] = useState(0);
  const [history, setHistory] = useState<HistoryPage | null>(null);
  const [latestRun, setLatestRun] = useState<AuditRun | null>(null);
  const [rules, setRules] = useState<RuleInfo[]>([]);
  const [loaded, setLoaded] = useState(false);
  const [message, setMessage] = useState<string | null>(null);
  const [status, setStatus] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const load = useCallback(async (live: () => boolean = () => true) => {
    const [findingPage, historyPage, runPage, ruleList] = await Promise.all([
      api.auditFindings({ status: filter === 'ALL' ? undefined : filter, page: 0, size: 50 }),
      api.auditHistory({ page: 0, size: 25 }),
      api.auditRuns(0, 1),
      api.auditRules(),
    ]);
    if (!live()) return;
    setFindings(findingPage.content);
    setFindingTotal(findingPage.totalElements);
    setHistory(historyPage);
    setLatestRun(runPage.content[0] ?? null);
    setRules(ruleList);
    setLoaded(true);
  }, [filter]);

  useEffect(() => {
    let alive = true;
    setMessage(null);
    load(() => alive).catch((e: Error) => {
      if (alive) setMessage(e.message);
    });
    return () => {
      alive = false;
    };
  }, [load]);

  const runAudit = async () => {
    if (busy) return;
    setBusy(true);
    setStatus(null);
    setMessage(null);
    try {
      const result = await api.runAudit();
      setLatestRun(result.run);
      setStatus(
        `Audit run ${result.run.id} finished: ${result.run.recordsScanned} match record(s) checked, `
        + `${result.run.deterministicFindings} deterministic finding(s), `
        + `AI audit ${result.run.aiStatus.toLowerCase()}.`,
      );
      await load();
    } catch (e) {
      setMessage(e instanceof Error ? e.message : 'the audit could not run');
    } finally {
      setBusy(false);
    }
  };

  const resolve = async (id: number, action: 'acknowledge' | 'dismiss') => {
    if (busy) return;
    setBusy(true);
    setStatus(null);
    setMessage(null);
    try {
      if (action === 'acknowledge') {
        await api.acknowledgeFinding(id);
        setStatus(`Finding ${id} acknowledged.`);
      } else {
        await api.dismissFinding(id);
        setStatus(`Finding ${id} dismissed.`);
      }
      await load();
    } catch (e) {
      setMessage(e instanceof Error ? e.message : 'the finding could not be updated');
    } finally {
      setBusy(false);
    }
  };

  return (
    <main>
      <h1>Match audit</h1>
      <p className="muted">
        Every match proposal and decision is kept in the match history. Deterministic rules always run on their own,
        without AI. When AI audit is enabled and an API key is set, a second pass asks the configured model for
        suspicious matches. Findings never change a payment: a person acknowledges or dismisses them.
      </p>
      <Alert message={message} />
      <Status message={status} />

      <section aria-labelledby="audit-run-heading" className="audit-section">
        <h2 id="audit-run-heading">Audit runs</h2>
        <div className="actions">
          <button type="button" className="primary" onClick={() => void runAudit()} disabled={busy}>
            Run audit
          </button>
        </div>
        {latestRun ? (
          <dl className="run-summary" aria-label="Latest audit run">
            <dt>Run</dt><dd>{latestRun.id} by {latestRun.requestedBy} at {when(latestRun.startedAt)}</dd>
            <dt>Records checked</dt><dd>{latestRun.recordsScanned}</dd>
            <dt>Findings</dt>
            <dd>{latestRun.deterministicFindings} deterministic, {latestRun.aiFindings} AI</dd>
            <dt>AI audit</dt>
            <dd>
              {latestRun.aiStatus}{latestRun.aiModel ? ` (${latestRun.aiModel})` : ''}
              {latestRun.aiMessage ? `: ${latestRun.aiMessage}` : ''}
            </dd>
          </dl>
        ) : (
          <p className="notice">{loaded ? 'No audit has run yet. Use Run audit to check the active matches.' : 'Loading...'}</p>
        )}
      </section>

      <section aria-labelledby="audit-findings-heading" className="audit-section">
        <h2 id="audit-findings-heading">Findings</h2>
        <div className="field inline">
          <label htmlFor="finding-filter">Show findings</label>
          <select id="finding-filter" value={filter}
                  onChange={(e) => { setFilter(e.target.value); setStatus(null); setMessage(null); }}>
            {FILTERS.map((f) => <option key={f.value} value={f.value}>{f.label}</option>)}
          </select>
        </div>
        {findings.length === 0 ? (
          <p className="notice">{loaded ? 'No findings for this filter.' : 'Loading...'}</p>
        ) : (
          <>
            <p className="muted">{findingTotal} finding(s).</p>
            <table>
              <caption className="sr-only">Audit findings</caption>
              <thead>
                <tr>
                  <th scope="col">Severity</th>
                  <th scope="col">Source</th>
                  <th scope="col">Rule</th>
                  <th scope="col">Finding</th>
                  <th scope="col">Match</th>
                  <th scope="col">Status</th>
                  <th scope="col">Actions</th>
                </tr>
              </thead>
              <tbody>
                {findings.map((f) => (
                  <tr key={f.id}>
                    <td><span className={severityClass(f.severity)}>{f.severity}</span></td>
                    <td>{sourceLabel(f)}</td>
                    <td><code>{f.ruleCode}</code></td>
                    <td>
                      <strong>{f.title}</strong>
                      <div>{f.detail}</div>
                      {f.timesSeen > 1 && <div className="muted">Seen {f.timesSeen} times</div>}
                    </td>
                    <td>
                      {f.paymentId !== null ? (
                        <Link to={`/payments/${f.paymentId}`}>Payment {f.paymentId}</Link>
                      ) : <span className="muted">No payment</span>}
                      {f.proposalId !== null && <div className="muted">Proposal {f.proposalId}</div>}
                      {f.invoiceId !== null && <div className="muted">Invoice {f.invoiceId}</div>}
                    </td>
                    <td>
                      {f.status}
                      {f.resolvedBy && <div className="muted">by {f.resolvedBy} at {when(f.resolvedAt)}</div>}
                      {f.resolutionNote && <div className="muted">Note: {f.resolutionNote}</div>}
                    </td>
                    <td className="row-actions">
                      {f.status === 'OPEN' && (
                        <>
                          <button type="button" disabled={busy}
                                  onClick={() => void resolve(f.id, 'acknowledge')}>Acknowledge</button>
                          <button type="button" disabled={busy}
                                  onClick={() => void resolve(f.id, 'dismiss')}>Dismiss</button>
                        </>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </>
        )}
      </section>

      <section aria-labelledby="audit-history-heading" className="audit-section">
        <h2 id="audit-history-heading">Match history</h2>
        <p className="muted">
          What the matching job and reviewers proposed, linked, approved, reopened or dropped. Newest first.
        </p>
        {history && history.content.length === 0 ? (
          <p className="notice">No match history yet.</p>
        ) : history ? (
          <table>
            <caption className="sr-only">Match history</caption>
            <thead>
              <tr>
                <th scope="col">When</th>
                <th scope="col">Event</th>
                <th scope="col">Match case</th>
                <th scope="col">Proposal</th>
                <th scope="col">Payments</th>
                <th scope="col">Invoices</th>
                <th scope="col">Amounts</th>
                <th scope="col">By</th>
              </tr>
            </thead>
            <tbody>
              {history.content.map((row) => (
                <tr key={row.id}>
                  <td>{when(row.occurredAt)}</td>
                  <td><span className="badge">{row.event}</span></td>
                  <td>{row.matchCase ?? ''}</td>
                  <td>{row.proposalId ?? 'none'}</td>
                  <td>
                    {row.paymentIds.length === 0 ? 'none' : row.paymentIds.map((id, i) => (
                      <span key={id}>{i > 0 ? ', ' : ''}<Link to={`/payments/${id}`}>{id}</Link></span>
                    ))}
                  </td>
                  <td>{row.invoiceIds.length === 0 ? 'none' : row.invoiceIds.join(', ')}</td>
                  <td>
                    {row.totalPayment !== null && <div>Paid {money(row.totalPayment, row.currency)}</div>}
                    {row.totalAllocated !== null && <div>Applied {money(row.totalAllocated, row.currency)}</div>}
                    {row.confidence !== null && <div className="muted">Confidence {row.confidence}</div>}
                  </td>
                  <td>{row.actor} ({row.source})</td>
                </tr>
              ))}
            </tbody>
          </table>
        ) : <p className="notice">Loading...</p>}
      </section>

      <section aria-labelledby="audit-rules-heading" className="audit-section">
        <h2 id="audit-rules-heading">Deterministic rules</h2>
        <details>
          <summary>{rules.length} rule(s) run without AI on every audit</summary>
          <ul>
            {rules.map((r) => <li key={r.code}><code>{r.code}</code>: {r.title}</li>)}
          </ul>
        </details>
      </section>
    </main>
  );
}
