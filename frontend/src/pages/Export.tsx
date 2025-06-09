import { useCallback, useEffect, useRef, useState } from 'react';
import { api, ApiError } from '../api';
import { Confirm } from '../components/Confirm';
import type { BatchItem, BatchPage, ExportSummary, ProfileItem, ReadyCount } from '../types';

interface Failure {
  message: string;
  code?: string;
}

export function Export() {
  const [profiles, setProfiles] = useState<ProfileItem[]>([]);
  const [profileId, setProfileId] = useState('');
  const [ready, setReady] = useState<ReadyCount | null>(null);
  const [batches, setBatches] = useState<BatchPage | null>(null);
  const [batchPage, setBatchPage] = useState(0);
  const [failure, setFailure] = useState<Failure | null>(null);
  const [result, setResult] = useState<ExportSummary | null>(null);
  const [confirmExport, setConfirmExport] = useState(false);
  const [reTarget, setReTarget] = useState<BatchItem | null>(null);
  const [useChosenProfile, setUseChosenProfile] = useState(false);
  const [maybeDelivered, setMaybeDelivered] = useState<Set<number>>(new Set());
  const [force, setForce] = useState(false);
  const [busy, setBusy] = useState(false);
  const inFlight = useRef(false);

  const refresh = useCallback(async (page: number) => {
    const [r, b] = await Promise.allSettled([api.exportReady(), api.exportBatches(page)]);
    if (r.status === 'fulfilled') setReady(r.value);
    if (b.status === 'fulfilled') setBatches(b.value);
    const bad = [r, b].find((x) => x.status === 'rejected');
    if (bad && bad.status === 'rejected') setFailure({ message: bad.reason instanceof Error ? bad.reason.message : 'could not load the export data' });
  }, []);

  useEffect(() => {
    void refresh(batchPage);
  }, [refresh, batchPage]);

  useEffect(() => {
    let live = true;
    api
      .exportProfiles()
      .then((p) => {
        if (!live) return;
        setProfiles(p);
        setProfileId((cur) => cur || (p[0] ? String(p[0].id) : ''));
      })
      .catch((e: Error) => live && setFailure({ message: e.message }));
    return () => {
      live = false;
    };
  }, []);

  const profileNumber = /^\d+$/.test(profileId) ? Number(profileId) : null;
  const chosenName = profiles.find((p) => String(p.id) === profileId)?.name ?? '';

  /** One request at a time. The ref answers before React re-renders, so a double click cannot send two. */
  const guarded = async (action: () => Promise<ExportSummary>, onError?: (e: ApiError) => void) => {
    if (inFlight.current) return;
    inFlight.current = true;
    setBusy(true);
    setFailure(null);
    setResult(null);
    try {
      setResult(await action());
      await refresh(batchPage);
    } catch (e) {
      if (e instanceof ApiError) {
        setFailure({ message: e.message, code: e.code });
        onError?.(e);
      } else {
        setFailure({ message: 'the request failed' });
      }
    } finally {
      inFlight.current = false;
      setBusy(false);
    }
  };

  const doExport = async () => {
    if (profileNumber === null) return;
    await guarded(() => api.runExport(profileNumber));
    setConfirmExport(false);
  };

  const openReExport = (b: BatchItem) => {
    setUseChosenProfile(false);
    setForce(false);
    setReTarget(b);
  };

  const doReExport = async () => {
    if (!reTarget) return;
    const target = reTarget;
    const body: { outputProfileId?: number; force?: boolean } = {};
    if (useChosenProfile && profileNumber !== null) body.outputProfileId = profileNumber;
    if (force && maybeDelivered.has(target.id)) body.force = true;
    await guarded(() => api.reExport(target.id, body), (e) => {
      if (e.code === 'FILE_MAYBE_DELIVERED') setMaybeDelivered((s) => new Set(s).add(target.id));
    });
    setReTarget(null);
  };

  const canExport = profileNumber !== null && (ready?.approvedPayments ?? 0) > 0 && !busy;

  return (
    <main>
      <h1>Export</h1>
      <p className="muted">An export writes every approved payment to a file in the outbound folder and marks those payments as exported.</p>

      <div role="alert" aria-live="assertive" className="errors">
        {failure && (
          <>
            <span>{failure.message}</span>
            {failure.code && <span className="muted"> (code: {failure.code})</span>}
          </>
        )}
      </div>

      <fieldset>
        <legend>Export approved payments</legend>
        <div className="field">
          <label htmlFor="export-profile">Output profile</label>
          <select id="export-profile" value={profileId} onChange={(e) => setProfileId(e.target.value)}>
            {profiles.map((p) => (
              <option key={p.id} value={p.id}>{p.name}</option>
            ))}
          </select>
        </div>
        <p>
          {ready === null
            ? 'Counting approved payments...'
            : `${ready.approvedPayments} approved payments are ready to export, ${ready.approvedAllocations} rows in the file.`}
        </p>
        <button type="button" className="primary" disabled={!canExport} onClick={() => setConfirmExport(true)}>Export</button>
      </fieldset>

      {result && (
        <section aria-label="Export result" className="banner">
          {result.batchId === null ? (
            <p>{result.message ?? 'Nothing to export.'}</p>
          ) : (
            <>
              <p className="banner-title">Batch {result.batchId} written</p>
              <p>File: {result.fileName}</p>
              <p>{result.rows} rows for {result.payments} payments.</p>
              {result.message && <p>{result.message}</p>}
            </>
          )}
        </section>
      )}

      <h2>Earlier exports</h2>
      <p className="muted">
        Re-export writes the rows of a batch again, for a file that was lost or could not be published. The payments keep their
        status. A re-export uses the profile the batch was written with, unless you choose otherwise in the confirmation.
      </p>
      {!batches && <p className="notice">Loading...</p>}
      {batches && batches.content.length === 0 && <p className="notice">No export has been made yet.</p>}
      {batches && batches.content.length > 0 && (
        <>
          <table>
            <thead>
              <tr>
                <th scope="col">Batch</th>
                <th scope="col">File</th>
                <th scope="col">Profile</th>
                <th scope="col" className="num">Rows</th>
                <th scope="col" className="num">Payments</th>
                <th scope="col">Created</th>
                <th scope="col">By</th>
                <th scope="col">Status</th>
                <th scope="col">Action</th>
              </tr>
            </thead>
            <tbody>
              {batches.content.map((b) => (
                <tr key={b.id}>
                  <td>{b.id}{b.reExport && b.sourceBatchId ? <span className="muted"> (re-export of {b.sourceBatchId})</span> : null}</td>
                  <td>{b.fileName}</td>
                  <td>{b.profileName}</td>
                  <td className="num">{b.rows}</td>
                  <td className="num">{b.payments}</td>
                  <td>{b.createdAt}</td>
                  <td>{b.createdBy}</td>
                  <td>{b.published ? 'published' : <span className="flag">not published</span>}</td>
                  <td>
                    <button type="button" disabled={busy} onClick={() => openReExport(b)}>Re-export batch {b.id}</button>
                    {maybeDelivered.has(b.id) && <span className="field-error"> The ERP may already have this file.</span>}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
          <nav className="pager" aria-label="Batch pages">
            <button type="button" disabled={batches.page <= 0} onClick={() => setBatchPage(batches.page - 1)}>Previous</button>
            <span>Page {batches.page + 1} of {Math.max(batches.totalPages, 1)}</span>
            <button type="button" disabled={batches.page + 1 >= batches.totalPages} onClick={() => setBatchPage(batches.page + 1)}>Next</button>
          </nav>
        </>
      )}

      {confirmExport && (
        <Confirm title="Export approved payments" confirmLabel="Export now" busyLabel="Exporting..." busy={busy}
                 onConfirm={() => void doExport()} onCancel={() => setConfirmExport(false)}>
          <p>This marks {ready?.approvedPayments} payments as exported and writes them to a file in the outbound folder.</p>
        </Confirm>
      )}
      {reTarget && (
        <Confirm title={`Re-export batch ${reTarget.id}`} confirmLabel="Re-export now" busyLabel="Re-exporting..." danger busy={busy}
                 onConfirm={() => void doReExport()} onCancel={() => setReTarget(null)}>
          <p>This creates a second file for batch {reTarget.id}. The ERP may import it again and book the same payments twice.</p>
          <p className="muted">It uses the profile of the batch ({reTarget.profileName}).</p>
          <div className="check">
            <input id="re-chosen" type="checkbox" className="inline-check" checked={useChosenProfile} disabled={profileNumber === null}
                   onChange={(e) => setUseChosenProfile(e.target.checked)} />
            <label htmlFor="re-chosen">Use the profile chosen above ({chosenName}) instead</label>
          </div>
          {maybeDelivered.has(reTarget.id) && (
            <div className="warn">
              <p>
                <strong>The ERP may already have this file.</strong> Check the ERP first. Forcing a regeneration writes the file
                again and the ERP may book the same payments twice.
              </p>
              <div className="check">
                <input id="force" type="checkbox" className="inline-check" checked={force} onChange={(e) => setForce(e.target.checked)} />
                <label htmlFor="force">Force a new file even though it may already be delivered</label>
              </div>
            </div>
          )}
        </Confirm>
      )}
    </main>
  );
}
