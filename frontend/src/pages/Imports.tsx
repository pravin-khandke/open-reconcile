import { useCallback, useEffect, useMemo, useRef, useState, type FormEvent } from 'react';
import { api } from '../api';
import { Alert, Status } from '../components/Alert';
import type { ImportFile, ImportPage, ProfileItem } from '../types';

const POLL_MS = 3000;
const MAX_POLL_MS = 30000;
const ACTIVE = new Set(['QUEUED', 'RUNNING']);

function Outcome({ f }: { f: ImportFile }) {
  if (f.status === 'DUPLICATE') {
    return (
      <>
        This exact file was already imported
        {f.duplicateOf !== null && <> (see import #{f.duplicateOf})</>}. Nothing was added.
      </>
    );
  }
  if (f.status === 'FAILED') return <span className="field-error">{f.message ?? 'The import failed.'}</span>;
  if (f.status === 'DONE') {
    return (
      <>
        {f.rowsImported ?? 0} imported, {f.rowsSkipped ?? 0} skipped
        {f.message ? <span className="muted"> {f.message}</span> : null}
      </>
    );
  }
  return <>{f.status === 'RUNNING' ? 'Reading the file...' : 'Waiting in the queue...'}</>;
}

export function Imports() {
  const [data, setData] = useState<ImportPage | null>(null);
  const [page, setPage] = useState(0);
  const [profiles, setProfiles] = useState<ProfileItem[]>([]);
  const [profileNote, setProfileNote] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);
  const [status, setStatus] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [chosen, setChosen] = useState<File | null>(null);
  const [profileId, setProfileId] = useState('');
  const [currency, setCurrency] = useState('');
  const fileInput = useRef<HTMLInputElement>(null);
  const [failures, setFailures] = useState(0);
  const [round, setRound] = useState(0);

  const load = useCallback(async (p: number) => {
    try {
      setData(await api.imports(p));
    } catch (e) {
      setMessage(e instanceof Error ? e.message : 'could not load imports');
    }
  }, []);

  useEffect(() => {
    void load(page);
  }, [load, page]);

  useEffect(() => {
    let live = true;
    api
      .importProfiles()
      .then((p) => live && setProfiles(p))
      .catch(() => live && setProfileNote('Could not load the input profiles. You can still upload: the file type is detected automatically.'));
    return () => {
      live = false;
    };
  }, []);

  const activeIds = useMemo(() => (data?.content ?? []).filter((f) => ACTIVE.has(f.status)).map((f) => f.id), [data]);
  const activeKey = activeIds.join(',');

  useEffect(() => {
    if (activeKey === '') return;
    const ids = activeKey.split(',').map(Number);
    let live = true;
    const delay = Math.min(POLL_MS * 2 ** failures, MAX_POLL_MS);
    const timer = setTimeout(() => {
      void Promise.allSettled(ids.map((id) => api.importStatus(id))).then((results) => {
        if (!live) return;
        const fresh = results.flatMap((r) => (r.status === 'fulfilled' ? [r.value] : []));
        setFailures(fresh.length < results.length ? failures + 1 : 0);
        setData((d) => (d ? { ...d, content: d.content.map((f) => fresh.find((n) => n.id === f.id) ?? f) } : d));
        setRound((r) => r + 1);
      });
    }, delay);
    return () => {
      live = false;
      clearTimeout(timer);
    };
  }, [activeKey, failures, round]);

  const upload = async (e: FormEvent) => {
    e.preventDefault();
    if (busy) return;
    setMessage(null);
    setStatus(null);
    if (!chosen) {
      setMessage('Choose a file first.');
      return;
    }
    if (chosen.size === 0) {
      setMessage('That file is empty.');
      return;
    }
    const cur = currency.trim().toUpperCase();
    if (cur && !/^[A-Z]{3}$/.test(cur)) {
      setMessage('Currency must be a three letter ISO code such as INR.');
      return;
    }
    setBusy(true);
    try {
      const row = await api.uploadImport(chosen, profileId ? Number(profileId) : undefined, cur || undefined);
      setStatus(row.status === 'DUPLICATE' ? 'This exact file was already imported.' : `${row.originalName} was accepted and is being read.`);
      setChosen(null);
      if (fileInput.current) fileInput.current.value = '';
      setFailures(0);
      if (page === 0) {
        // the answer is the new row: show it without asking for the list again
        setData((d) => {
          const rest = (d?.content ?? []).filter((f) => f.id !== row.id);
          const total = (d?.totalElements ?? 0) + (rest.length === (d?.content.length ?? 0) ? 1 : 0);
          return { page: 0, size: d?.size ?? 20, totalPages: Math.max(d?.totalPages ?? 1, 1), totalElements: total, content: [row, ...rest] };
        });
      } else {
        setPage(0);
      }
    } catch (err) {
      setMessage(err instanceof Error ? err.message : 'the upload failed');
    } finally {
      setBusy(false);
    }
  };

  return (
    <main>
      <h1>Imports</h1>
      <form onSubmit={(e) => void upload(e)}>
        <fieldset>
          <legend>Upload a file</legend>
          <div className="fields">
            <div className="field">
              <label htmlFor="import-file">File</label>
              <input id="import-file" type="file" ref={fileInput} onChange={(e) => setChosen(e.target.files?.[0] ?? null)} />
              <span className="help">The server checks the content and picks the matching plugin. A same file is never imported twice.</span>
            </div>
            <div className="field">
              <label htmlFor="import-profile">Input profile (optional)</label>
              <select id="import-profile" value={profileId} onChange={(e) => setProfileId(e.target.value)}>
                <option value="">Detect automatically</option>
                {profiles.map((p) => (
                  <option key={p.id} value={p.id}>{p.name}</option>
                ))}
              </select>
            </div>
            <div className="field">
              <label htmlFor="import-currency">Currency (optional)</label>
              <input id="import-currency" value={currency} maxLength={3} onChange={(e) => setCurrency(e.target.value)} />
              <span className="help">A three letter ISO code, for files that do not say which currency they use.</span>
            </div>
          </div>
          <button type="submit" className="primary" disabled={busy}>Upload</button>
        </fieldset>
      </form>
      <Alert message={message} />
      <Status message={status} />
      {profileNote && <p className="notice">{profileNote}</p>}
      {!data && !message && <p className="notice">Loading...</p>}
      {data && data.content.length === 0 && <p className="notice">No imports yet.</p>}
      {data && data.content.length > 0 && (
        <>
          <table>
            <thead>
              <tr>
                <th scope="col">File</th>
                <th scope="col">Status</th>
                <th scope="col">Result</th>
                <th scope="col">Received</th>
              </tr>
            </thead>
            <tbody>
              {data.content.map((f) => (
                <tr key={f.id}>
                  <td>{f.originalName}</td>
                  <td><span className="badge">{f.status}</span></td>
                  <td><Outcome f={f} /></td>
                  <td>{f.createdAt ?? ''}</td>
                </tr>
              ))}
            </tbody>
          </table>
          <nav className="pager" aria-label="Pages">
            <button type="button" disabled={data.page <= 0} onClick={() => setPage(data.page - 1)}>Previous</button>
            <span>Page {data.page + 1} of {Math.max(data.totalPages, 1)}</span>
            <button type="button" disabled={data.page + 1 >= data.totalPages} onClick={() => setPage(data.page + 1)}>Next</button>
          </nav>
        </>
      )}
    </main>
  );
}
