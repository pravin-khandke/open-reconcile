import { formatMoney } from '../money';
import type { PaymentDetail } from '../types';

/** The one sentence a reviewer must read before approving: how the payment relates to the invoices. */
export function DifferenceBanner({ detail }: { detail: PaymentDetail }) {
  const p = detail.proposal;
  if (!p) {
    return (
      <section className="banner neutral" aria-label="Difference summary">
        <p className="banner-title">No proposal for this payment.</p>
      </section>
    );
  }
  const diff = p.difference ?? 0;
  const money = (v: number) => formatMoney(Math.abs(v), detail.currency);
  const invoices = new Set(p.allocations.map((a) => a.invoiceId)).size;
  let title: string;
  switch (p.matchCase) {
    case 'EXACT':
      title = 'Exact match';
      break;
    case 'OVERPAYMENT':
      title = diff > 0 ? `Overpaid by ${money(diff)}` : 'Overpayment';
      break;
    case 'UNDERPAYMENT':
      title = diff < 0 ? `Short by ${money(diff)}` : 'Underpayment';
      break;
    case 'SPLIT':
      title = `Split across ${invoices} ${invoices === 1 ? 'invoice' : 'invoices'}`;
      break;
    case 'MULTI_PAYMENT':
      title = `Part of a multi-payment match with ${p.paymentIds.length} payments`;
      break;
    default:
      title = 'No match proposed';
  }
  const showDiff = (p.matchCase === 'SPLIT' || p.matchCase === 'MULTI_PAYMENT') && diff !== 0;
  const tone = diff !== 0 || p.warning ? 'attention' : 'ok';
  return (
    <section className={`banner ${tone}`} aria-label="Difference summary">
      <p className="banner-case">Case: <strong>{p.matchCase}</strong></p>
      <p className="banner-title">{title}</p>
      {showDiff && <p>{diff > 0 ? `Overpaid by ${money(diff)}` : `Short by ${money(diff)}`}</p>}
    </section>
  );
}
