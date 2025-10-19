import { useState, type FormEvent } from 'react';
import { savePaymentMapping } from '../mappingApi';

interface Props {
  paymentId: number;
  customerId: number;
  customerName: string;
  payer: string | null;
  micr?: string | null;
  onClose: () => void;
}

/**
 * Asks a reviewer who linked a payment by hand whether the payer alias, the MICR or both should be remembered
 * for the linked customer. A saved mapping makes later payments with the same alias or MICR identify the
 * customer automatically during matching.
 */
export function MappingPrompt({ paymentId, customerId, customerName, payer, micr, onClose }: Props) {
  const payerText = payer?.trim() ?? '';
  const micrText = micr?.trim() ?? '';
  const hasAlias = payerText.length > 0;
  const hasMicr = micrText.length > 0;
  const [aliasChecked, setAliasChecked] = useState(hasAlias);
  const [micrChecked, setMicrChecked] = useState(hasMicr);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [saved, setSaved] = useState<string | null>(null);

  if (!hasAlias && !hasMicr) return null;

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (!aliasChecked && !micrChecked) {
      setError('Choose the payer alias, the MICR or both.');
      return;
    }
    setBusy(true);
    setError(null);
    try {
      await savePaymentMapping(paymentId, { customerId, saveMicr: micrChecked, saveAlias: aliasChecked });
      const parts: string[] = [];
      if (aliasChecked) parts.push('payer alias');
      if (micrChecked) parts.push('MICR');
      setSaved(parts.join(' and '));
    } catch (err) {
      setError((err as Error).message);
    } finally {
      setBusy(false);
    }
  }

  if (saved) {
    return (
      <section aria-label="Payment mapping">
        <h2>Payment mapping</h2>
        <p role="status" className="notice">
          Mapping saved. Future payments with this {saved} will be matched to {customerName} automatically.
        </p>
        <button type="button" onClick={onClose}>Close</button>
      </section>
    );
  }

  return (
    <section aria-label="Payment mapping">
      <h2>Remember this payment for {customerName}?</h2>
      <p className="muted">
        Save the mapping so future payments with the same payer alias or MICR are identified automatically.
      </p>
      <form onSubmit={submit}>
        {hasAlias && (
          <label className="check">
            <input type="checkbox" checked={aliasChecked} disabled={busy}
                   onChange={(e) => setAliasChecked(e.target.checked)} />
            Map payer alias &quot;{payerText}&quot; to {customerName}
          </label>
        )}
        {hasMicr && (
          <label className="check">
            <input type="checkbox" checked={micrChecked} disabled={busy}
                   onChange={(e) => setMicrChecked(e.target.checked)} />
            Map MICR &quot;{micrText}&quot; to {customerName}
          </label>
        )}
        {error && <p role="alert" className="field-error">{error}</p>}
        <div className="actions">
          <button type="submit" disabled={busy}>Save mapping</button>
          <button type="button" disabled={busy} onClick={onClose}>Not now</button>
        </div>
      </form>
    </section>
  );
}
