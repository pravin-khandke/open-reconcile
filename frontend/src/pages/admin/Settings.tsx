import { useEffect, useState, type FormEvent } from 'react';
import { api, ApiError } from '../../api';
import { Alert, Status } from '../../components/Alert';
import {
  SETTING_DEFINITIONS, SETTING_GROUPS, crossCheck, validateSetting, type SettingDefinition,
} from '../../settingsDefinition';

export function Settings() {
  const [saved, setSaved] = useState<Record<string, string> | null>(null);
  const [values, setValues] = useState<Record<string, string>>({});
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [message, setMessage] = useState<string | null>(null);
  const [status, setStatus] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    let live = true;
    api
      .settings()
      .then((s) => {
        if (!live) return;
        setSaved(s);
        setValues(s);
      })
      .catch((e: Error) => live && setMessage(e.message));
    return () => {
      live = false;
    };
  }, []);

  if (!saved) {
    return (
      <main>
        <h1>Settings</h1>
        <Alert message={message} />
        {!message && <p className="notice">Loading...</p>}
      </main>
    );
  }

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (busy) return;
    setStatus(null);
    setMessage(null);
    const changed = SETTING_DEFINITIONS.filter((d) => values[d.key] !== saved[d.key]);
    if (changed.length === 0) {
      setErrors({});
      setStatus('Nothing to save: no setting was changed.');
      return;
    }
    const found: Record<string, string> = {};
    for (const d of changed) {
      const err = validateSetting(d, values[d.key] ?? '');
      if (err) found[d.key] = err;
    }
    if (Object.keys(found).length === 0) Object.assign(found, crossCheck(values, new Set(changed.map((d) => d.key))));
    setErrors(found);
    if (Object.keys(found).length > 0) {
      setMessage('Some settings are not valid. Nothing was saved.');
      return;
    }
    const body: Record<string, string> = {};
    for (const d of changed) body[d.key] = d.type === 'path' ? values[d.key] : values[d.key].trim();
    setBusy(true);
    try {
      const next = await api.saveSettings(body);
      setSaved(next);
      setValues(next);
      setErrors({});
      setStatus('Settings saved.');
    } catch (err) {
      if (err instanceof ApiError && err.errors) setErrors(err.errors);
      setMessage(err instanceof Error ? err.message : 'could not save');
    } finally {
      setBusy(false);
    }
  };

  const field = (d: SettingDefinition) => {
    const id = `setting-${d.key}`;
    const err = errors[d.key];
    const describedBy = `${id}-help${err ? ` ${id}-err` : ''}`;
    const common = {
      id,
      'aria-invalid': err ? true : undefined,
      'aria-describedby': describedBy,
    };
    return (
      <div className="field" key={d.key}>
        <label htmlFor={id}>{d.label}</label>
        {d.type === 'choice' ? (
          <select {...common} value={values[d.key] ?? ''} onChange={(e) => setValues({ ...values, [d.key]: e.target.value })}>
            {(d.options ?? []).map((option) => (
              <option key={option} value={option}>{d.optionLabels?.[option] ?? option}</option>
            ))}
          </select>
        ) : (
          <input {...common} type="text" value={values[d.key] ?? ''} autoComplete="off" spellCheck={false}
                 onChange={(e) => setValues({ ...values, [d.key]: e.target.value })} />
        )}
        <span id={`${id}-help`} className="help">
          {d.unit ? `(${d.unit}) ` : ''}{d.help} Default: {d.default}
        </span>
        {err && <span id={`${id}-err`} className="field-error">{err}</span>}
      </div>
    );
  };

  return (
    <main>
      <h1>Settings</h1>
      <p className="muted">Changes apply at once and are logged with your user name. Only the settings you change are sent.</p>
      <Alert message={message} />
      <Status message={status} />
      <form onSubmit={(e) => void submit(e)} noValidate>
        {SETTING_GROUPS.map((g) => (
          <fieldset key={g}>
            <legend>{g}</legend>
            <div className="fields">{SETTING_DEFINITIONS.filter((d) => d.group === g).map(field)}</div>
          </fieldset>
        ))}
        <button type="submit" className="primary" disabled={busy}>Save settings</button>
      </form>
    </main>
  );
}
