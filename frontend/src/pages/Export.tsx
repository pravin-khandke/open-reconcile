import { useCallback, useEffect, useRef, useState } from 'react';
import { api, ApiError } from '../api';
import { useAuth } from '../auth';
import { Confirm } from '../components/Confirm';
import type { ExportSummary, OutputProfile } from '../types';

interface Failure {
  message: string;
  code?: string;
}

export function Export() {
  const { user } = useAuth();
  const isAdmin = user?.role === 'ADMIN';
  const [profiles, setProfiles] = useState<OutputProfile[]>([]);
  const [profileId, setProfileId] = useState('');
  const [approved, setApproved] = useState<number | null>(null);
  const [failure, setFailure] = useState<Failure | null>(null);
  const [result, setResult] = useState<ExportSummary | null>(null);
  const [confirmExport, setConfirmExport] = useState(false);
  const [confirmRe, setConfirmRe] = useState(false);
  const [batchId, setBatchId] = useState('');
  const [maybeDelivered, setMaybeDelivered] = useState<string | null>(null);
  const [force, setForce] = useState(false);
  const [busy, setBusy] = useState(false);
  const inFlight = useRef(false);

  const loadCount = useCallback(async () => {
    try {
      setApproved((await api.queue('APPROVED', 0, 1)).totalElements);
    } catch (e) {
      setFailure({ message: e instanceof Error ? e.message : 'could not count approved payments' });
    }
  }, []);

  useEffect(() => {
    void loadCount();
  }, [loadCount]);

  useEffect(() => {
    if (!isAdmin) return;
    let live = true;
    api
      .outputProfiles()
      .then((p) => {
        if (!live) return;
        setProfiles(p);
        setProfileId((cur) => cur || (p[0] ? String(p[0].id) : ''));
      })
      .catch((e: Error) => live && setFailure({ message: e.message }));
    return () => {
      live = false;
    };
  }, [isAdmin]);

  const profileNumber = /^\d+$/.test(profileId) ? Number(profileId) : null;
  const batchNumber = /^\d+$/.test(batchId) ? Number(batchId) : null;

  /** Runs one request at a time. A second click while one is running is ignored (the ref answers before React re-renders). */
  const guarded = async (action: () => Promise<ExportSummary>, onError?: (e: ApiError) => void) => {
    if (inFlight.current) return;
    inFlight.current = true;
    setBusy(true);
    setFailure(null);
    setResult(null);
    try {
      setResult(await action());
      await loadCount();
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
    setConfirmExport(false);
    if (profileNumber === null) return;
    await guarded(() => api.runExport(profileNumber));
  };

  const doReExport = async () => {
    setConfirmRe(false);
    if (batchNumber === null) return;
    const body: { outputProfileId?: number; force?: boolean } = {};
    if (profileNumber !== null) body.outputProfileId = profileNumber;
    const useForce = force && maybeDelivered === batchId;
    if (useForce) body.force = true;
    await guarded(() => api.reExport(batchNumber, body), (e) => {
      if (e.code === 'FILE_MAYBE_DELIVERED') setMaybeDelivered(batchId);
    });
  };

  const canExport = profileNumber !== null && (approved ?? 0) > 0 && !busy;

  return (
    <main>
      <h1>Export</h1>
      <p className="muted">
        An export writes every approved payment to a file in the outbound folder and marks those payments as exported.
      </p>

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
        {isAdmin ? (
          <div className="field">
            <label htmlFor="export-profile">Output profile</label>
            <select id="export-profile" value={profileId} onChange={(e) => setProfileId(e.target.value)}>
              {profiles.map((p) => (
                <option key={p.id} value={p.id}>{p.name}</option>
              ))}
            </select>
          </div>
        ) : (
          <div className="field">
            <label htmlFor="export-profile-id">Output profile ID</label>
            <input id="export-profile-id" inputMode="numeric" value={profileId} onChange={(e) => setProfileId(e.target.value.trim())} />
            <span className="help">Only an administrator can list the profiles. Ask for the ID of the profile to use.</span>
          </div>
        )}
        <p>
          {approved === null ? 'Counting approved payments...' : `${approved} approved payments are ready to export.`}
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

      <fieldset>
        <legend>Re-export an earlier batch</legend>
        <p className="muted">
          Use this when a file was lost or could not be published. The payments keep their status. The batch id is in the
          message of the export that created it. The profile chosen above is used.
        </p>
        <div className="field">
          <label htmlFor="batch-id">Batch id</label>
          <input id="batch-id" inputMode="numeric" value={batchId}
                 onChange={(e) => {
                   setBatchId(e.target.value.trim());
                   setForce(false);
                 }} />
        </div>
        {maybeDelivered !== null && maybeDelivered === batchId && (
          <div className="warn">
            <p>
              <strong>The ERP may already have this file.</strong> Check the ERP first. Forcing a regeneration writes the file
              again and the ERP may book the same payments twice.
            </p>
            <div className="check">
              <input id="force" type="checkbox" checked={force} onChange={(e) => setForce(e.target.checked)} />
              <label htmlFor="force">Force a new file even though it may already be delivered</label>
            </div>
          </div>
        )}
        <button type="button" disabled={batchNumber === null || busy} onClick={() => setConfirmRe(true)}>Re-export batch</button>
      </fieldset>

      {confirmExport && (
        <Confirm title="Export approved payments" confirmLabel="Export now" busy={busy} onConfirm={() => void doExport()} onCancel={() => setConfirmExport(false)}>
          <p>This marks {approved} payments as exported and writes them to a file in the outbound folder.</p>
        </Confirm>
      )}
      {confirmRe && (
        <Confirm title={`Re-export batch ${batchId}`} confirmLabel="Re-export now" danger busy={busy} onConfirm={() => void doReExport()} onCancel={() => setConfirmRe(false)}>
          <p>This creates a second file for batch {batchId}. The ERP may import it again and book the same payments twice.</p>
          {force && maybeDelivered === batchId && <p><strong>Force is on: the earlier file may already have been delivered.</strong></p>}
        </Confirm>
      )}
    </main>
  );
}
