import { toMinor } from '../money';
import type { PaymentDetail } from '../types';

export interface Confirmations {
  /** The payment is larger than what is allocated. */
  overpayment: boolean;
  /** An invoice would stay open (or the proposal is short). */
  underpayment: boolean;
}

/**
 * Which explicit confirmations the reviewer must tick. Comparisons use exact minor units. The server
 * has the last word (it applies its own tolerance), so this is conservative on purpose.
 */
export function neededConfirmations(d: PaymentDetail): Confirmations {
  const p = d.proposal;
  if (!p) return { overpayment: false, underpayment: false };
  const diff = p.difference === null ? 0n : toMinor(p.difference);
  let over = diff > 0n;
  let under = diff < 0n;
  if (d.amount !== null && p.matchCase !== 'MULTI_PAYMENT') {
    if (toMinor(d.amount) > toMinor(p.allocatedTotal)) over = true;
  }
  const perInvoice = new Map<number, bigint>();
  for (const a of p.allocations) perInvoice.set(a.invoiceId, (perInvoice.get(a.invoiceId) ?? 0n) + toMinor(a.amount));
  for (const a of p.allocations) {
    const sum = perInvoice.get(a.invoiceId);
    if (sum !== undefined && toMinor(a.invoiceRemaining) - sum > 0n) under = true;
  }
  return { overpayment: over, underpayment: under };
}
