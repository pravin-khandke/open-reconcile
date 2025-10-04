import { useCallback, useEffect, useState } from 'react';
import { api } from '../../api';
import { Alert } from '../../components/Alert';
import type { PluginView } from '../../types';

export function Plugins() {
  const [plugins, setPlugins] = useState<PluginView[] | null>(null);
  const [message, setMessage] = useState<string | null>(null);
  const [busyId, setBusyId] = useState<string | null>(null);

  const load = useCallback(async () => {
    try {
      setPlugins(await api.plugins());
    } catch (e) {
      setMessage(e instanceof Error ? e.message : 'could not load plugins');
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  const toggle = async (p: PluginView, enabled: boolean) => {
    if (busyId) return;
    setBusyId(p.id);
    setMessage(null);
    try {
      const updated = await api.setPluginEnabled(p.id, enabled);
      setPlugins((list) => list?.map((x) => (x.id === updated.id ? updated : x)) ?? list);
    } catch (e) {
      setMessage(e instanceof Error ? e.message : 'the request failed');
    } finally {
      setBusyId(null);
    }
  };

  return (
    <main>
      <h1>Plugins</h1>
      <p className="muted">
        File type plugins read bank files. Plugin jars are installed by placing them in the plugins folder on the server and
        restarting the application. There is no upload here. Plugins run inside the application, so install only jars you trust.
      </p>
      <Alert message={message} />
      {!plugins && !message && <p className="notice">Loading...</p>}
      {plugins && (
        <table>
          <thead>
            <tr>
              <th scope="col">Name</th>
              <th scope="col">Id</th>
              <th scope="col">Version</th>
              <th scope="col">Source</th>
              <th scope="col">File types</th>
              <th scope="col">Enabled</th>
            </tr>
          </thead>
          <tbody>
            {plugins.map((p) => (
              <tr key={p.id}>
                <td>{p.name}</td>
                <td>{p.id}</td>
                <td>{p.version}</td>
                <td><span className="badge">{p.source}</span></td>
                <td>{p.fileTypes.join(', ')}</td>
                <td>
                  {p.loadError !== null ? (
                    <span className="field-error">Failed to load: {p.loadError}</span>
                  ) : (
                    <label>
                      <input type="checkbox" className="inline-check" checked={p.enabled} disabled={!p.toggleable || busyId !== null}
                             aria-label={`Enabled: ${p.name}`} onChange={(e) => void toggle(p, e.target.checked)} />
                      {p.enabled ? ' enabled' : ' disabled'}
                    </label>
                  )}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </main>
  );
}
