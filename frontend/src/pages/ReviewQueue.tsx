import { useEffect, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { api } from '../api';
import { formatMoney } from '../money';
import { STATUSES, type QueuePage, type Status } from '../types';

function asStatus(value: string | null): Status {
  return STATUSES.find((s) => s === value) ?? 'PROPOSED';
}

export function ReviewQueue() {
  const [params, setParams] = useSearchParams();
  const status = asStatus(params.get('status'));
  const page = Math.max(0, Number(params.get('page')) || 0);
  const [data, setData] = useState<QueuePage | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let live = true;
    setData(null);
    setError(null);
    api
      .queue(status, page)
      .then((d) => live && setData(d))
      .catch((e: Error) => live && setError(e.message));
    return () => {
      live = false;
    };
  }, [status, page]);

  return (
    <main className="queue">
      <h1>Review queue</h1>
      <div className="field inline">
        <label htmlFor="status">Status</label>
        <select id="status" value={status} onChange={(e) => setParams({ status: e.target.value })}>
          {STATUSES.map((s) => (
            <option key={s} value={s}>{s}</option>
          ))}
        </select>
      </div>
      <div role="alert" aria-live="assertive" className="errors">{error}</div>
      {!data && !error && <p className="notice">Loading...</p>}
      {data && data.content.length === 0 && <p className="notice">Nothing to review with status {status}.</p>}
      {data && data.content.length > 0 && (
        <>
          <table>
            <thead>
              <tr>
                <th scope="col">Payer</th>
                <th scope="col" className="num">Amount</th>
                <th scope="col">Date</th>
                <th scope="col">Status</th>
                <th scope="col">Confidence</th>
                <th scope="col">Flags</th>
              </tr>
            </thead>
            <tbody>
              {data.content.map((r) => (
                <tr key={r.id}>
                  <td><Link to={`/payments/${r.id}`}>{r.payer || '(no payer)'}</Link></td>
                  <td className="num">{r.amount === null ? '-' : formatMoney(r.amount, r.currency)}</td>
                  <td>{r.date ?? '-'}</td>
                  <td>{r.status}</td>
                  <td>
                    {r.confidence !== null ? (
                      <span className="badge">{Math.round(r.confidence * 100)}%</span>
                    ) : (
                      '-'
                    )}
                    {r.matchCase && <span className="muted"> {r.matchCase}</span>}
                  </td>
                  <td>
                    {r.needsManualEntry && <span className="flag">needs manual entry</span>}
                    {r.lowConfidenceCount > 0 && (
                      <span className="flag">{r.lowConfidenceCount} low confidence {r.lowConfidenceCount === 1 ? 'field' : 'fields'}</span>
                    )}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
          <nav className="pager" aria-label="Pages">
            <button type="button" disabled={data.page <= 0}
                    onClick={() => setParams({ status, page: String(data.page - 1) })}>Previous</button>
            <span>Page {data.page + 1} of {Math.max(data.totalPages, 1)} ({data.totalElements} payments)</span>
            <button type="button" disabled={data.page + 1 >= data.totalPages}
                    onClick={() => setParams({ status, page: String(data.page + 1) })}>Next</button>
          </nav>
        </>
      )}
    </main>
  );
}
