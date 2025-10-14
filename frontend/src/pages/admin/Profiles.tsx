import { useCallback, useEffect, useRef, useState, type FormEvent } from 'react';
import { api, ApiError, saveBlob } from '../../api';
import { Alert, Status } from '../../components/Alert';
import { Confirm } from '../../components/Confirm';
import type { InputProfile, InputProfileBody, OutputColumn, OutputProfile, OutputProfileBody, ProfileFormat, ProfileKind } from '../../types';

// Values the backend accepts (profile/CanonicalField, ExportField, OutputProfileService.ENCODINGS, InputProfileSpec.DELIMITERS).
const CANONICAL_FIELDS = ['CUSTOMER_REF', 'CUSTOMER_NAME', 'INVOICE_NO', 'AMOUNT', 'CURRENCY', 'DATE', 'DUE_DATE', 'UTR', 'CHEQUE_NO', 'NARRATION', 'PAYER'];
const EXPORT_FIELDS = ['PAYMENT_DATE', 'PAYMENT_REF', 'PAYER', 'CUSTOMER_REF', 'CUSTOMER_NAME', 'INVOICE_NO', 'APPLIED_AMOUNT', 'PAYMENT_AMOUNT', 'CURRENCY', 'MATCH_CASE', 'STATUS'];
const ENCODINGS = ['UTF-8', 'ISO-8859-1', 'windows-1252', 'UTF-16LE'];
const DELIMITERS: [string, string][] = [[',', 'Comma'], [';', 'Semicolon'], ['\t', 'Tab'], ['|', 'Pipe']];
const KINDS: ProfileKind[] = ['BANK_STATEMENT', 'INVOICES', 'CUSTOMERS'];
const FORMATS: ProfileFormat[] = ['CSV', 'XLS', 'XLSX'];

type Errors = Record<string, string>;

function FieldError({ errors, name }: { errors: Errors; name: string }) {
  return errors[name] ? <span className="field-error">{errors[name]}</span> : null;
}

/** Errors the form has no place for (unknown keys), so a server message is never lost. */
function Leftover({ errors, known }: { errors: Errors; known: (k: string) => boolean }) {
  const rest = Object.entries(errors).filter(([k]) => !known(k));
  if (rest.length === 0) return null;
  return <ul>{rest.map(([k, v]) => <li key={k}><span className="muted">{k}: </span><span className="field-error">{v}</span></li>)}</ul>;
}

function ImportBox({ onImport, onDone }: { onImport: (f: File, rename: boolean) => Promise<unknown>; onDone: () => void }) {
  const [file, setFile] = useState<File | null>(null);
  const [rename, setRename] = useState(false);
  const [message, setMessage] = useState<string | null>(null);
  const [errors, setErrors] = useState<Errors>({});
  const [busy, setBusy] = useState(false);
  const input = useRef<HTMLInputElement>(null);

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (busy) return;
    setMessage(null);
    setErrors({});
    if (!file) {
      setMessage('Choose a profile JSON file first.');
      return;
    }
    setBusy(true);
    try {
      await onImport(file, rename);
      setFile(null);
      if (input.current) input.current.value = '';
      onDone();
    } catch (err) {
      setMessage(err instanceof Error ? err.message : 'the import failed');
      if (err instanceof ApiError && err.errors) setErrors(err.errors);
    } finally {
      setBusy(false);
    }
  };

  return (
    <form onSubmit={(e) => void submit(e)}>
      <fieldset>
        <legend>Import a profile from JSON</legend>
        <div className="field">
          <label htmlFor="profile-json">Profile JSON file</label>
          <input id="profile-json" type="file" accept=".json,application/json" ref={input} onChange={(e) => setFile(e.target.files?.[0] ?? null)} />
        </div>
        <div className="check">
          <input id="profile-rename" type="checkbox" className="inline-check" checked={rename} onChange={(e) => setRename(e.target.checked)} />
          <label htmlFor="profile-rename">Rename if the name is taken</label>
        </div>
        <Alert message={message} />
        <Leftover errors={errors} known={() => false} />
        <button type="submit" disabled={busy}>Import JSON</button>
      </fieldset>
    </form>
  );
}

// ---------------------------------------------------------------- input profiles

interface MapRow { target: string; source: string }

const emptyInput = (): InputProfileBody => ({
  name: '', kind: 'BANK_STATEMENT', format: 'CSV', delimiter: ',', hasHeader: true, dateFormat: 'dd/MM/yyyy', columnMap: {},
});

function InputForm({ initial, onSaved, onCancel, onConflict }: {
  initial: InputProfile | null; onSaved: () => void; onCancel: () => void; onConflict: () => void;
}) {
  const [draft, setDraft] = useState<InputProfileBody>(initial ?? emptyInput());
  const [rows, setRows] = useState<MapRow[]>(Object.entries(initial?.columnMap ?? {}).map(([target, source]) => ({ target, source })));
  const [errors, setErrors] = useState<Errors>({});
  const [message, setMessage] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const set = <K extends keyof InputProfileBody>(k: K, v: InputProfileBody[K]) => setDraft({ ...draft, [k]: v });

  const save = async (e: FormEvent) => {
    e.preventDefault();
    if (busy) return;
    setBusy(true);
    setMessage(null);
    setErrors({});
    const columnMap: Record<string, string> = {};
    for (const r of rows) columnMap[r.target] = r.source;
    const body: InputProfileBody = { ...draft, delimiter: draft.format === 'CSV' ? draft.delimiter ?? ',' : null, columnMap };
    try {
      if (initial) await api.updateInputProfile(initial.id, { ...body, version: initial.version });
      else await api.createInputProfile(body);
      onSaved();
    } catch (err) {
      setMessage(err instanceof Error ? err.message : 'could not save');
      if (err instanceof ApiError) {
        if (err.errors) setErrors(err.errors);
        if (err.code === 'VERSION_CONFLICT') onConflict();
      }
    } finally {
      setBusy(false);
    }
  };

  const used = new Set(rows.map((r) => r.target));
  const addRow = () => {
    const target = CANONICAL_FIELDS.find((f) => !used.has(f));
    if (target) setRows([...rows, { target, source: '' }]);
  };
  const patchRow = (i: number, p: Partial<MapRow>) => setRows(rows.map((r, j) => (j === i ? { ...r, ...p } : r)));

  return (
    <form onSubmit={(e) => void save(e)} noValidate>
      <fieldset>
        <legend>{initial ? `Edit input profile ${initial.name}` : 'New input profile'}</legend>
        <Alert message={message} />
        <div className="fields">
          <div className="field">
            <label htmlFor="ip-name">Name</label>
            <input id="ip-name" value={draft.name} onChange={(e) => set('name', e.target.value)} aria-invalid={errors.name ? true : undefined} />
            <FieldError errors={errors} name="name" />
          </div>
          <div className="field">
            <label htmlFor="ip-kind">Kind</label>
            <select id="ip-kind" value={draft.kind} onChange={(e) => set('kind', e.target.value as ProfileKind)}>
              {KINDS.map((k) => <option key={k} value={k}>{k}</option>)}
            </select>
            <FieldError errors={errors} name="kind" />
          </div>
          <div className="field">
            <label htmlFor="ip-format">Format</label>
            <select id="ip-format" value={draft.format} onChange={(e) => set('format', e.target.value as ProfileFormat)}>
              {FORMATS.map((k) => <option key={k} value={k}>{k}</option>)}
            </select>
            <FieldError errors={errors} name="format" />
          </div>
          {draft.format === 'CSV' && (
            <div className="field">
              <label htmlFor="ip-delimiter">Delimiter</label>
              <select id="ip-delimiter" value={draft.delimiter ?? ','} onChange={(e) => set('delimiter', e.target.value)}>
                {DELIMITERS.map(([v, l]) => <option key={l} value={v}>{l}</option>)}
              </select>
              <FieldError errors={errors} name="delimiter" />
            </div>
          )}
          <div className="field">
            <label htmlFor="ip-date">Date format</label>
            <input id="ip-date" value={draft.dateFormat} onChange={(e) => set('dateFormat', e.target.value)} aria-describedby="ip-date-help" />
            <span id="ip-date-help" className="help">Letters y, M and d with separators, such as dd/MM/yyyy.</span>
            <FieldError errors={errors} name="dateFormat" />
          </div>
          <div className="check">
            <input id="ip-header" type="checkbox" className="inline-check" checked={draft.hasHeader} onChange={(e) => set('hasHeader', e.target.checked)} />
            <label htmlFor="ip-header">The file has a header row</label>
          </div>
          <FieldError errors={errors} name="hasHeader" />
        </div>
        <fieldset>
          <legend>Column mapping</legend>
          <p className="help">
            {draft.hasHeader ? 'Source is the column name in the header row.' : 'There is no header row, so the source is the column number, counting from 1.'}
          </p>
          {rows.map((r, i) => (
            <div className="field inline" key={r.target + i}>
              <label htmlFor={`map-target-${i}`} className="sr-only">Target field {i + 1}</label>
              <select id={`map-target-${i}`} value={r.target} onChange={(e) => patchRow(i, { target: e.target.value })}>
                {CANONICAL_FIELDS.filter((f) => f === r.target || !used.has(f)).map((f) => <option key={f} value={f}>{f}</option>)}
              </select>
              <label htmlFor={`map-source-${i}`} className="sr-only">Source column {i + 1}</label>
              <input id={`map-source-${i}`} value={r.source} onChange={(e) => patchRow(i, { source: e.target.value })}
                     aria-invalid={errors[`columnMap.${r.target}`] ? true : undefined} />
              <button type="button" onClick={() => setRows(rows.filter((_, j) => j !== i))}>Remove mapping</button>
              <FieldError errors={errors} name={`columnMap.${r.target}`} />
            </div>
          ))}
          <FieldError errors={errors} name="columnMap" />
          <button type="button" onClick={addRow} disabled={used.size >= CANONICAL_FIELDS.length}>Add mapping</button>
        </fieldset>
        <Leftover errors={errors} known={(k) => ['name', 'kind', 'format', 'delimiter', 'dateFormat', 'hasHeader', 'columnMap'].includes(k) || rows.some((r) => `columnMap.${r.target}` === k)} />
        <div className="actions">
          <button type="submit" className="primary" disabled={busy}>Save profile</button>
          <button type="button" onClick={onCancel}>Cancel</button>
        </div>
      </fieldset>
    </form>
  );
}

// ---------------------------------------------------------------- output profiles

const emptyOutput = (): OutputProfileBody => ({
  name: '', format: 'CSV', delimiter: ',', header: true, dateFormat: 'yyyy-MM-dd', encoding: 'UTF-8', utf8Bom: false, decimalSeparator: '.',
  columns: [{ field: 'PAYMENT_DATE', label: 'Date' }],
});

function OutputForm({ initial, onSaved, onCancel, onConflict }: {
  initial: OutputProfile | null; onSaved: () => void; onCancel: () => void; onConflict: () => void;
}) {
  const [draft, setDraft] = useState<OutputProfileBody>(initial ?? emptyOutput());
  const [errors, setErrors] = useState<Errors>({});
  const [message, setMessage] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const set = <K extends keyof OutputProfileBody>(k: K, v: OutputProfileBody[K]) => setDraft({ ...draft, [k]: v });
  const csv = draft.format === 'CSV';

  const setColumns = (columns: OutputColumn[]) => setDraft({ ...draft, columns });
  const move = (i: number, by: -1 | 1) => {
    const cols = [...draft.columns];
    [cols[i], cols[i + by]] = [cols[i + by], cols[i]];
    setColumns(cols);
  };
  const patch = (i: number, p: Partial<OutputColumn>) => setColumns(draft.columns.map((c, j) => (j === i ? { ...c, ...p } : c)));

  const save = async (e: FormEvent) => {
    e.preventDefault();
    if (busy) return;
    setBusy(true);
    setMessage(null);
    setErrors({});
    const body: OutputProfileBody = {
      ...draft,
      delimiter: csv ? draft.delimiter ?? ',' : null,
      encoding: csv ? draft.encoding : 'UTF-8',
      utf8Bom: csv && draft.utf8Bom,
    };
    try {
      if (initial) await api.updateOutputProfile(initial.id, { ...body, version: initial.version });
      else await api.createOutputProfile(body);
      onSaved();
    } catch (err) {
      setMessage(err instanceof Error ? err.message : 'could not save');
      if (err instanceof ApiError) {
        if (err.errors) setErrors(err.errors);
        if (err.code === 'VERSION_CONFLICT') onConflict();
      }
    } finally {
      setBusy(false);
    }
  };

  return (
    <form onSubmit={(e) => void save(e)} noValidate>
      <fieldset>
        <legend>{initial ? `Edit output profile ${initial.name}` : 'New output profile'}</legend>
        <Alert message={message} />
        <div className="fields">
          <div className="field">
            <label htmlFor="op-name">Name</label>
            <input id="op-name" value={draft.name} onChange={(e) => set('name', e.target.value)} aria-invalid={errors.name ? true : undefined} />
            <FieldError errors={errors} name="name" />
          </div>
          <div className="field">
            <label htmlFor="op-format">Format</label>
            <select id="op-format" value={draft.format} onChange={(e) => set('format', e.target.value as ProfileFormat)}>
              {FORMATS.map((k) => <option key={k} value={k}>{k}</option>)}
            </select>
            <FieldError errors={errors} name="format" />
          </div>
          {csv && (
            <>
              <div className="field">
                <label htmlFor="op-delimiter">Delimiter</label>
                <select id="op-delimiter" value={draft.delimiter ?? ','} onChange={(e) => set('delimiter', e.target.value)}>
                  {DELIMITERS.map(([v, l]) => <option key={l} value={v}>{l}</option>)}
                </select>
                <FieldError errors={errors} name="delimiter" />
              </div>
              <div className="field">
                <label htmlFor="op-encoding">Encoding</label>
                <select id="op-encoding" value={draft.encoding} onChange={(e) => set('encoding', e.target.value)}>
                  {ENCODINGS.map((k) => <option key={k} value={k}>{k}</option>)}
                </select>
                <FieldError errors={errors} name="encoding" />
              </div>
              <div className="check">
                <input id="op-bom" type="checkbox" className="inline-check" checked={draft.utf8Bom} onChange={(e) => set('utf8Bom', e.target.checked)} />
                <label htmlFor="op-bom">Write a byte order mark (UTF-8 or UTF-16LE only)</label>
                <FieldError errors={errors} name="utf8Bom" />
              </div>
            </>
          )}
          <div className="field">
            <label htmlFor="op-decimal">Decimal separator</label>
            <select id="op-decimal" value={draft.decimalSeparator} onChange={(e) => set('decimalSeparator', e.target.value)}>
              <option value=".">Dot (.)</option>
              <option value=",">Comma (,)</option>
            </select>
            <FieldError errors={errors} name="decimalSeparator" />
          </div>
          <div className="field">
            <label htmlFor="op-date">Date format</label>
            <input id="op-date" value={draft.dateFormat} onChange={(e) => set('dateFormat', e.target.value)} />
            <FieldError errors={errors} name="dateFormat" />
          </div>
          <div className="check">
            <input id="op-header" type="checkbox" className="inline-check" checked={draft.header} onChange={(e) => set('header', e.target.checked)} />
            <label htmlFor="op-header">Write a header row</label>
          </div>
        </div>
        <fieldset>
          <legend>Columns, in file order</legend>
          <FieldError errors={errors} name="columns" />
          {draft.columns.map((c, i) => (
            <fieldset key={i}>
              <legend>Column {i + 1}</legend>
              <div className="fields">
                <div className="field">
                  <label htmlFor={`col-field-${i}`}>Field</label>
                  <select id={`col-field-${i}`} value={c.field} onChange={(e) => patch(i, { field: e.target.value })}>
                    {EXPORT_FIELDS.map((f) => <option key={f} value={f}>{f}</option>)}
                  </select>
                </div>
                <div className="field">
                  <label htmlFor={`col-label-${i}`}>Label</label>
                  <input id={`col-label-${i}`} value={c.label} onChange={(e) => patch(i, { label: e.target.value })} />
                </div>
              </div>
              <div className="row-actions">
                <button type="button" disabled={i === 0} onClick={() => move(i, -1)}>Move up</button>
                <button type="button" disabled={i === draft.columns.length - 1} onClick={() => move(i, 1)}>Move down</button>
                <button type="button" onClick={() => setColumns(draft.columns.filter((_, j) => j !== i))}>Remove column</button>
              </div>
            </fieldset>
          ))}
          <button type="button" onClick={() => setColumns([...draft.columns, { field: 'PAYER', label: '' }])}>Add column</button>
        </fieldset>
        <Leftover errors={errors} known={(k) => ['name', 'format', 'delimiter', 'encoding', 'utf8Bom', 'decimalSeparator', 'dateFormat', 'columns'].includes(k)} />
        <div className="actions">
          <button type="submit" className="primary" disabled={busy}>Save profile</button>
          <button type="button" onClick={onCancel}>Cancel</button>
        </div>
      </fieldset>
    </form>
  );
}

// ---------------------------------------------------------------- the page

type Tab = 'input' | 'output';
type Editing = { kind: 'new' } | { kind: 'edit'; id: number } | null;

export function Profiles() {
  const [tab, setTab] = useState<Tab>('input');
  const [inputs, setInputs] = useState<InputProfile[] | null>(null);
  const [outputs, setOutputs] = useState<OutputProfile[] | null>(null);
  const [editing, setEditing] = useState<Editing>(null);
  const [message, setMessage] = useState<string | null>(null);
  const [status, setStatus] = useState<string | null>(null);
  const [conflict, setConflict] = useState(false);
  const [deleting, setDeleting] = useState<{ id: number; name: string } | null>(null);
  const [busy, setBusy] = useState(false);

  const load = useCallback(async () => {
    try {
      if (tab === 'input') setInputs(await api.inputProfiles());
      else setOutputs(await api.outputProfiles());
    } catch (e) {
      setMessage(e instanceof Error ? e.message : 'could not load profiles');
    }
  }, [tab]);

  useEffect(() => {
    void load();
  }, [load]);

  const switchTab = (t: Tab) => {
    setTab(t);
    setEditing(null);
    setMessage(null);
    setStatus(null);
    setConflict(false);
  };

  const afterChange = async (text: string) => {
    setEditing(null);
    setConflict(false);
    setStatus(text);
    await load();
  };

  const remove = async () => {
    if (!deleting || busy) return;
    const target = deleting;
    setDeleting(null);
    setBusy(true);
    setMessage(null);
    try {
      if (tab === 'input') await api.deleteInputProfile(target.id);
      else await api.deleteOutputProfile(target.id);
      await afterChange(`Profile ${target.name} was deleted.`);
    } catch (e) {
      setMessage(e instanceof Error ? e.message : 'could not delete');
    } finally {
      setBusy(false);
    }
  };

  const download = async (id: number) => {
    setMessage(null);
    try {
      const file = await (tab === 'input' ? api.downloadInputProfile(id) : api.downloadOutputProfile(id));
      saveBlob(file.blob, file.fileName);
    } catch (e) {
      setMessage(e instanceof Error ? e.message : 'could not download the profile');
    }
  };

  const list = tab === 'input' ? inputs : outputs;
  const editingInput = editing?.kind === 'edit' ? inputs?.find((p) => p.id === editing.id) ?? null : null;
  const editingOutput = editing?.kind === 'edit' ? outputs?.find((p) => p.id === editing.id) ?? null : null;

  return (
    <main>
      <h1>Profiles</h1>
      <div className="tabs" role="tablist" aria-label="Profile type">
        <button type="button" role="tab" aria-selected={tab === 'input'} onClick={() => switchTab('input')}>Input profiles</button>
        <button type="button" role="tab" aria-selected={tab === 'output'} onClick={() => switchTab('output')}>Output profiles</button>
      </div>
      <Alert message={message} />
      <Status message={status} />
      {conflict && <button type="button" onClick={() => { setConflict(false); setEditing(null); void load(); }}>Reload profiles</button>}

      {!list && !message && <p className="notice">Loading...</p>}
      {list && (
        <table>
          <thead>
            <tr>
              <th scope="col">Name</th>
              <th scope="col">Format</th>
              <th scope="col">Version</th>
              <th scope="col">Actions</th>
            </tr>
          </thead>
          <tbody>
            {list.map((p) => (
              <tr key={p.id}>
                <td>{p.name}</td>
                <td>{p.format}</td>
                <td>{p.version}</td>
                <td className="row-actions">
                  <button type="button" aria-label={`Edit ${p.name}`} onClick={() => { setEditing({ kind: 'edit', id: p.id }); setConflict(false); setStatus(null); }}>Edit</button>
                  <button type="button" aria-label={`Export JSON of ${p.name}`} onClick={() => void download(p.id)}>Export JSON</button>
                  <button type="button" className="danger" aria-label={`Delete ${p.name}`} disabled={busy} onClick={() => setDeleting({ id: p.id, name: p.name })}>Delete</button>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}

      {!editing && (
        <button type="button" onClick={() => { setEditing({ kind: 'new' }); setStatus(null); }}>
          {tab === 'input' ? 'New input profile' : 'New output profile'}
        </button>
      )}
      {editing && tab === 'input' && (editing.kind === 'new' || editingInput) && (
        <InputForm key={editing.kind === 'edit' ? `${editing.id}:${editingInput?.version}` : 'new'} initial={editingInput}
                   onSaved={() => void afterChange('Profile saved.')} onCancel={() => setEditing(null)} onConflict={() => setConflict(true)} />
      )}
      {editing && tab === 'output' && (editing.kind === 'new' || editingOutput) && (
        <OutputForm key={editing.kind === 'edit' ? `${editing.id}:${editingOutput?.version}` : 'new'} initial={editingOutput}
                    onSaved={() => void afterChange('Profile saved.')} onCancel={() => setEditing(null)} onConflict={() => setConflict(true)} />
      )}

      <ImportBox
        key={tab}
        onImport={(f, rename) => (tab === 'input' ? api.importInputProfile(f, rename) : api.importOutputProfile(f, rename))}
        onDone={() => void afterChange('Profile imported.')}
      />

      {deleting && (
        <Confirm title="Delete profile" danger confirmLabel="Delete profile" onConfirm={() => void remove()} onCancel={() => setDeleting(null)}>
          <p>Delete the profile {deleting.name}? A profile that was used by imports or exports cannot be deleted.</p>
        </Confirm>
      )}
    </main>
  );
}
