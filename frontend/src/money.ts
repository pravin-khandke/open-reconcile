// Amounts are kept as decimal text or exact units of 0.0001 (BigInt), matching the backend's
// NUMERIC(19,4). Floating point is used only by Intl.NumberFormat for display.

const AMOUNT = /^\d+(\.\d{1,4})?$/;
const SCALE = 10000n;

/** Validates a typed amount (digits, at most four decimals). Returns the trimmed text or null. */
export function parseAmount(text: string): string | null {
  const t = text.trim();
  return AMOUNT.test(t) ? t : null;
}

/** Exact units of 0.0001 for a decimal text or a JSON number with at most four decimals. */
export function toMinor(value: string | number): bigint {
  const text = typeof value === 'number' ? value.toFixed(4) : value.trim();
  const m = /^(-?)(\d+)(?:\.(\d{1,4}))?$/.exec(text);
  if (!m) throw new Error(`not an amount: ${text}`);
  const units = BigInt(m[2]) * SCALE + BigInt((m[3] ?? '').padEnd(4, '0') || '0');
  return m[1] ? -units : units;
}

export function fromMinor(minor: bigint): string {
  const neg = minor < 0n;
  const abs = neg ? -minor : minor;
  let frac = (abs % SCALE).toString().padStart(4, '0').replace(/0+$/, '');
  if (frac.length < 2) frac = (frac + '00').slice(0, 2);
  const text = `${abs / SCALE}.${frac}`;
  return neg ? `-${text}` : text;
}

/** Text for an input box: two to four decimals, never exponent notation. */
export function amountText(value: number | null): string {
  return value === null || value === undefined ? '' : fromMinor(toMinor(value));
}

function locale(currency: string): string {
  return currency === 'INR' ? 'en-IN' : 'en-US';
}

/** INR is grouped the Indian way (1,25,000.00), everything else the US way. */
export function formatMoney(value: number | string, currency: string | null): string {
  const cur = currency && /^[A-Z]{3}$/.test(currency) ? currency : 'USD';
  const number = typeof value === 'number' ? value : Number(fromMinor(toMinor(value)));
  return new Intl.NumberFormat(locale(cur), { style: 'currency', currency: cur }).format(number);
}
