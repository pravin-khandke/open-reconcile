// Amounts are kept as decimal text or exact minor units (BigInt). Floating point is used only
// by Intl.NumberFormat for display.

const AMOUNT = /^\d+(\.\d{1,2})?$/;

/** Validates a typed amount (digits, at most two decimals). Returns the trimmed text or null. */
export function parseAmount(text: string): string | null {
  const t = text.trim();
  return AMOUNT.test(t) ? t : null;
}

/** Minor units (cents, paise) of a decimal text or of a JSON number with at most two decimals. */
export function toMinor(value: string | number): bigint {
  const text = typeof value === 'number' ? value.toFixed(2) : value.trim();
  const m = /^(-?)(\d+)(?:\.(\d{1,2}))?$/.exec(text);
  if (!m) throw new Error(`not an amount: ${text}`);
  const units = BigInt(m[2]) * 100n + BigInt((m[3] ?? '').padEnd(2, '0') || '0');
  return m[1] ? -units : units;
}

export function fromMinor(minor: bigint): string {
  const neg = minor < 0n;
  const abs = neg ? -minor : minor;
  const text = `${abs / 100n}.${(abs % 100n).toString().padStart(2, '0')}`;
  return neg ? `-${text}` : text;
}

/** Text for an input box: two decimals, never exponent notation. */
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
