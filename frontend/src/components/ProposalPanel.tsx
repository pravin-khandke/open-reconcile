import { useState, type FormEvent } from 'react';
import { formatMoney, parseAmount } from '../money';
import type { PaymentDetail } from '../types';

interface Props {
  detail: PaymentDetail;
  busy: boolean;
  onUnlink: (invoiceId: number) => void;
  onLink: (invoiceId: number, amount: string) => void;
}

export function ProposalPanel({ detail, busy, onUnlink, onLink }: Props) {
  const p = detail.proposal;
  const open = detail.status === 'NEW' || detail.status === 'PROPOSED';
  const multi = p?.matchCase === 'MULTI_PAYMENT';
  const [invoiceId, setInvoiceId] = useState('');
  const [amount, setAmount] = useState('');
  const [formError, setFormError] = useState<string | null>(null);

  function submit(e: FormEvent) {
    e.preventDefault();
    const amt = parseAmount(amount);
    if (!/^\d+$/.test(invoiceId.trim())) return setFormError('Invoice id must be a number.');
    if (!amt || Number(amt) <= 0) return setFormError('Amount must be above zero with at most four decimals.');
    setFormError(null);
    onLink(Number(invoiceId.trim()), amt);
    setInvoiceId('');
    setAmount('');
  }

  return (
    <section aria-label="Proposal">
      <h2>Proposal</h2>
      {p ? (
        <>
          <table>
            <thead>
              <tr>
                <th scope="col">Invoice</th>
                <th scope="col">Customer</th>
                <th scope="col" className="num">Remaining</th>
                <th scope="col" className="num">Allocated</th>
                {open && <th scope="col"><span className="sr-only">Actions</span></th>}
              </tr>
            </thead>
            <tbody>
              {p.allocations.map((a) => (
                <tr key={`${a.paymentId}-${a.invoiceId}`}>
                  <td>{a.invoiceNumber}</td>
                  <td>{a.customerName}</td>
                  <td className="num">{formatMoney(a.invoiceRemaining, a.currency)}</td>
                  <td className="num">{formatMoney(a.amount, a.currency)}</td>
                  {open && (
                    <td>
                      {a.paymentId === detail.id && (
                        <button type="button" aria-label={`Unlink ${a.invoiceNumber}`} disabled={busy || multi}
                                onClick={() => onUnlink(a.invoiceId)}>Unlink</button>
                      )}
                    </td>
                  )}
                </tr>
              ))}
              {p.allocations.length === 0 && (
                <tr><td colSpan={open ? 5 : 4}>No invoices linked.</td></tr>
              )}
            </tbody>
          </table>
          {p.contested && <p className="flag">Contested: another proposal competes for the same invoice. The first approval wins.</p>}
          {p.evidence.length > 0 && (
            <>
              <h3>Evidence</h3>
              <ul>{p.evidence.map((e, i) => <li key={i}>{e}</li>)}</ul>
            </>
          )}
        </>
      ) : (
        <p>No invoice is linked yet.</p>
      )}
      {detail.warnings.length > 0 && (
        <>
          <h3>Warnings</h3>
          <ul className="warnings">{detail.warnings.map((w, i) => <li key={i}>{w}</li>)}</ul>
        </>
      )}
      {open && multi && (
        <p className="notice">
          Link and unlink are not available for a multi-payment match, because the payments are approved together.
          Mark one payment unmatched or edit it to send them all back to NEW, then link again.
        </p>
      )}
      {open && !multi && (
        <form onSubmit={submit} className="link-form">
          <h3>Link invoice</h3>
          <p className="muted">Invoice search is not available yet, enter the numeric invoice id.</p>
          <div className="field">
            <label htmlFor="link-invoice">Invoice id</label>
            <input id="link-invoice" inputMode="numeric" value={invoiceId} onChange={(e) => setInvoiceId(e.target.value)} />
          </div>
          <div className="field">
            <label htmlFor="link-amount">Allocate amount</label>
            <input id="link-amount" inputMode="decimal" value={amount} onChange={(e) => setAmount(e.target.value)} />
          </div>
          {formError && <p className="field-error" role="alert">{formError}</p>}
          <button type="submit" disabled={busy}>Link invoice</button>
        </form>
      )}
    </section>
  );
}
