// Mirrors the backend enum SettingKey (admin/SettingKey.java) exactly: same keys, same defaults, same rules.
// The backend has no endpoint that lists setting metadata, so the form is built from this one file.
// A test reads SettingKey.java and fails when a key or a default drifts apart.
// Values are text on purpose: tolerance and thresholds are decimals and are never turned into floats.

export type SettingType = 'decimal' | 'fraction' | 'int' | 'currencyList' | 'currency' | 'path' | 'mode' | 'ocrLanguage' | 'choice';
export type SettingGroup = 'Matching' | 'Currencies' | 'Folders' | 'OCR' | 'Audit' | 'Data';

export interface SettingDefinition {
  key: string;
  label: string;
  group: SettingGroup;
  type: SettingType;
  unit?: string;
  default: string;
  min?: number;
  max?: number;
  /** Allowed values for a choice setting. */
  options?: string[];
  /** Display names for choice values, falling back to the value itself. */
  optionLabels?: Record<string, string>;
  help: string;
}

export const SETTING_GROUPS: SettingGroup[] = ['Matching', 'Currencies', 'Folders', 'OCR', 'Audit', 'Data'];

const PATH_NOTE = 'The server checks this path and refuses one it cannot use.';

export const SETTING_DEFINITIONS: SettingDefinition[] = [
  { key: 'AMOUNT_TOLERANCE', label: 'Amount tolerance', group: 'Matching', type: 'decimal', default: '0.00',
    help: 'How far a payment may differ from an invoice and still count as exact. A non-negative decimal such as 0.00 or 1.50.' },
  { key: 'DATE_WINDOW_DAYS', label: 'Date window', group: 'Matching', type: 'int', unit: 'days', default: '30', min: 1,
    help: 'How many days apart a payment and an invoice may be. A whole number of at least 1.' },
  { key: 'MAX_SPLIT_INVOICES', label: 'Maximum invoices in one split', group: 'Matching', type: 'int', default: '6', min: 2, max: 10,
    help: 'Most invoices combined in one split suggestion. A whole number from 2 to 10.' },
  { key: 'CONFIDENCE_HIGH', label: 'Confidence high', group: 'Matching', type: 'fraction', default: '0.90',
    help: 'Matches at or above this confidence count as strong. A decimal from 0 to 1.' },
  { key: 'CONFIDENCE_LOW', label: 'Confidence low', group: 'Matching', type: 'fraction', default: '0.60',
    help: 'Below this a match is weak. A decimal from 0 to 1, lower than Confidence high.' },
  { key: 'ENABLED_CURRENCIES', label: 'Enabled currencies', group: 'Currencies', type: 'currencyList', default: 'INR,USD',
    help: 'Comma separated uppercase ISO 4217 codes, for example INR,USD,EUR. No conversion happens.' },
  { key: 'DEFAULT_CURRENCY', label: 'Default currency', group: 'Currencies', type: 'currency', default: 'INR',
    help: 'One uppercase ISO 4217 code. It must be one of the enabled currencies.' },
  { key: 'INBOUND_PATH', label: 'Inbound folder', group: 'Folders', type: 'path', default: '/data/inbound',
    help: `Where dropped files are picked up. An absolute path. ${PATH_NOTE}` },
  { key: 'OUTBOUND_PATH', label: 'Outbound folder', group: 'Folders', type: 'path', default: '/data/outbound',
    help: `Where export files are written. An absolute path. ${PATH_NOTE}` },
  { key: 'OUTBOUND_FILE_MODE', label: 'Outbound file mode', group: 'Folders', type: 'mode', default: '0640',
    help: 'Octal permissions of export files, such as 0640.' },
  { key: 'PLUGIN_PATH', label: 'Plugin folder', group: 'Folders', type: 'path', default: '/data/plugins',
    help: `Where plugin jars are placed. Jars load at startup. An absolute path. ${PATH_NOTE}` },
  { key: 'INBOUND_POLL_SECONDS', label: 'Inbound check interval', group: 'Folders', type: 'int', unit: 'seconds', default: '30', min: 5, max: 3600,
    help: 'How often the inbound folder is checked. A whole number from 5 to 3600.' },
  { key: 'OCR_LANGUAGE', label: 'OCR language', group: 'OCR', type: 'ocrLanguage', default: 'eng',
    help: 'Lowercase three letter codes joined with plus, such as eng or eng+hin.' },
  { key: 'OCR_LOW_CONFIDENCE', label: 'OCR low confidence level', group: 'OCR', type: 'fraction', default: '0.70',
    help: 'Fields read below this confidence are highlighted for review. A decimal from 0 to 1.' },
  { key: 'OCR_ENGINE', label: 'OCR route', group: 'OCR', type: 'choice', options: ['TESSERACT', 'AI'], default: 'TESSERACT',
    optionLabels: { TESSERACT: 'TESSERACT (local, no per page cost)', AI: 'AI (Spring AI, per page cost)' },
    help: 'Where check pages are read. TESSERACT runs the built-in Tesseract 5 engine locally with no per page AI service cost. AI sends each page image to the configured Spring AI vision model. Both routes go through the same human review.' },
  { key: 'AI_AUDIT_ENABLED', label: 'AI audit', group: 'Audit', type: 'choice', options: ['false', 'true'], default: 'false',
    optionLabels: { false: 'No', true: 'Yes' },
    help: 'When Yes, an audit run also asks the configured AI model to review matches. Deterministic rules always run without AI. Findings never change a payment.' },
  { key: 'AI_AUDIT_MAX_RECORDS', label: 'AI audit record limit', group: 'Audit', type: 'int', default: '50', min: 1, max: 500,
    help: 'Most recent matches sent to the AI audit in one run. A whole number from 1 to 500.' },
  { key: 'RETENTION_DAYS', label: 'Retention period', group: 'Data', type: 'int', unit: 'days', default: '365', min: 1,
    help: 'How long uploaded files and check images are kept. A whole number of at least 1.' },
];

export const isPathSetting = (d: SettingDefinition) => d.type === 'path';

const DECIMAL = /^(\d+)(\.\d+)?$/;
const INTEGER = /^\d{1,9}$/;
const CODE = /^[A-Z]{3}$/;

/** A decimal in [0,1] as an integer scaled by 10^12, or null. Exact, no floating point. */
export function fractionScaled(v: string): bigint | null {
  const m = DECIMAL.exec(v.trim());
  if (!m || m[1].length > 1 || (m[2] && m[2].length > 13)) return null;
  const scaled = BigInt(m[1]) * 10n ** 12n + BigInt(((m[2] ?? '.').slice(1) + '000000000000').slice(0, 12));
  return scaled > 10n ** 12n ? null : scaled;
}

/** An error message, or null when the value is acceptable. The server stays the authority. */
export function validateSetting(d: SettingDefinition, raw: string): string | null {
  const v = d.type === 'path' ? raw : raw.trim();
  switch (d.type) {
    case 'decimal':
      return DECIMAL.test(v) ? null : 'must be a non-negative decimal such as 0.00 or 1.50';
    case 'fraction':
      return fractionScaled(v) === null ? 'must be a decimal between 0 and 1' : null;
    case 'int': {
      const n = INTEGER.test(v) ? Number(v) : NaN;
      const min = d.min ?? 0;
      const max = d.max ?? Number.MAX_SAFE_INTEGER;
      if (Number.isNaN(n) || n < min || n > max) {
        return d.max !== undefined ? `must be a whole number from ${min} to ${max}` : `must be a whole number of at least ${min}`;
      }
      return null;
    }
    case 'currencyList': {
      if (!v) return 'must list at least one currency';
      const seen = new Set<string>();
      for (const p of v.split(',')) {
        if (!CODE.test(p)) return `'${p}' is not a valid uppercase ISO 4217 code`;
        if (seen.has(p)) return `duplicate currency ${p}`;
        seen.add(p);
      }
      return null;
    }
    case 'currency':
      return CODE.test(v) ? null : 'must be a valid uppercase ISO 4217 code';
    case 'path':
      if (!v.trim()) return 'must not be blank';
      if (v !== v.trim()) return 'must not start or end with a space';
      if (!v.startsWith('/')) return 'must be an absolute path';
      if (v.split('/').includes('..')) return "must not contain '..' segments";
      return null;
    case 'mode':
      return /^[0-7]{3,4}$/.test(v) ? null : 'must be an octal file mode such as 0640';
    case 'ocrLanguage':
      return /^[a-z]{3}(\+[a-z]{3})*$/.test(v) ? null : 'must look like eng or eng+hin (lowercase 3-letter codes)';
    case 'choice':
      return d.options?.includes(v) ? null : `must be one of ${(d.options ?? []).join(', ')}`;
  }
}

/** Rules that span keys, checked on the values as they would be after saving. Keys are the fields to blame. */
export function crossCheck(values: Record<string, string>, changed: Set<string>): Record<string, string> {
  const errors: Record<string, string> = {};
  if (changed.has('CONFIDENCE_LOW') || changed.has('CONFIDENCE_HIGH')) {
    const low = fractionScaled(values.CONFIDENCE_LOW ?? '');
    const high = fractionScaled(values.CONFIDENCE_HIGH ?? '');
    if (low !== null && high !== null && low >= high) {
      errors[changed.has('CONFIDENCE_LOW') ? 'CONFIDENCE_LOW' : 'CONFIDENCE_HIGH'] = 'Confidence low must be lower than Confidence high';
    }
  }
  if (changed.has('ENABLED_CURRENCIES') || changed.has('DEFAULT_CURRENCY')) {
    const list = (values.ENABLED_CURRENCIES ?? '').split(',');
    if (!list.includes(values.DEFAULT_CURRENCY ?? '')) errors.DEFAULT_CURRENCY = 'must be one of the enabled currencies';
  }
  return errors;
}
