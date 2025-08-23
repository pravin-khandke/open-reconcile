import type { ChangeEvent } from 'react';
import type { PaymentDetail } from '../types';

export type FormValues = Record<FieldKey, string>;
export type FieldKey = 'payer' | 'amount' | 'currency' | 'date' | 'chequeNo' | 'utr' | 'reference' | 'narration' | 'direction';

interface FieldDef {
  key: FieldKey;
  label: string;
  type?: string;
}

const FIELDS: FieldDef[] = [
  { key: 'payer', label: 'Payer' },
  { key: 'amount', label: 'Amount' },
  { key: 'currency', label: 'Currency' },
  { key: 'date', label: 'Date', type: 'date' },
  { key: 'chequeNo', label: 'Cheque no' },
  { key: 'utr', label: 'UTR' },
  { key: 'reference', label: 'Reference' },
  { key: 'narration', label: 'Narration' },
  { key: 'direction', label: 'Direction' },
];

export const FIELD_KEYS = FIELDS.map((f) => f.key);

interface Props {
  detail: PaymentDetail;
  values: FormValues;
  editable: boolean;
  amountError: string | null;
  onChange: (key: FieldKey, value: string) => void;
}

export function PaymentFields({ detail, values, editable, amountError, onChange }: Props) {
  const low = new Set(detail.lowConfidenceFields);
  return (
    <div className="fields">
      {FIELDS.map((f) => {
        const id = `f-${f.key}`;
        const isLow = low.has(f.key);
        const conf = detail.confidence[f.key];
        const pct = conf === undefined ? null : `${Math.round(conf * 100)}%`;
        const note = isLow
          ? `⚠ Low confidence${pct ? ` (${pct})` : ''}`
          : detail.manuallyCorrectedFields.includes(f.key)
            ? 'Corrected by hand'
            : pct
              ? `OCR ${pct}`
              : null;
        const common = {
          id,
          name: f.key,
          disabled: !editable,
          'aria-describedby': note ? `${id}-note` : undefined,
          'aria-invalid': f.key === 'amount' && amountError ? true : undefined,
        };
        return (
          <div key={f.key} className={`field${isLow ? ' low-confidence' : ''}`}>
            <label htmlFor={id}>{f.label}</label>
            {f.key === 'direction' ? (
              <select {...common} value={values.direction}
                      onChange={(e: ChangeEvent<HTMLSelectElement>) => onChange('direction', e.target.value)}>
                {values.direction === 'UNKNOWN' && <option value="UNKNOWN" disabled>Not set</option>}
                <option value="CREDIT">CREDIT</option>
                <option value="DEBIT">DEBIT</option>
              </select>
            ) : (
              <input {...common} type={f.type ?? 'text'} value={values[f.key]}
                     inputMode={f.key === 'amount' ? 'decimal' : undefined}
                     onChange={(e: ChangeEvent<HTMLInputElement>) => onChange(f.key, e.target.value)} />
            )}
            {note && <span id={`${id}-note`} className={isLow ? 'low-note' : 'muted'}>{note}</span>}
            {f.key === 'amount' && amountError && <span className="field-error">{amountError}</span>}
          </div>
        );
      })}
    </div>
  );
}
