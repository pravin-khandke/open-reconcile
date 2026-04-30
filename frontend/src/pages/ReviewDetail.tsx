import { useCallback, useEffect, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { ApiError, api } from '../api';
import { neededConfirmations } from '../components/approval';
import { DifferenceBanner } from '../components/DifferenceBanner';
import { FIELD_KEYS, PaymentFields, type FieldKey, type FormValues } from '../components/PaymentFields';
import { MappingPrompt } from '../components/MappingPrompt';
import { ProposalPanel } from '../components/ProposalPanel';
import { amountText, parseAmount } from '../money';
import type { EditRequest, PaymentDetail } from '../types';

function toForm(d: PaymentDetail): FormValues {
  return {
    payer: d.payer ?? '',
    amount: amountText(d.amount),
    currency: d.currency ?? '',
    date: d.date ?? '',
    chequeNo: d.chequeNo ?? '',
    utr: d.utr ?? '',
    reference: d.reference ?? '',
    narration: d.narration ?? '',
    direction: d.direction,
  };
}

export function ReviewDetail() {
  const id = Number(useParams().id);
  const navigate = useNavigate();
  const [detail, setDetail] = useState<PaymentDetail | null>(null);
  const [form, setForm] = useState<FormValues | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [imageFailed, setImageFailed] = useState(false);
  const [amountError, setAmountError] = useState<string | null>(null);
  const [overOk, setOverOk] = useState(false);
  const [underOk, setUnderOk] = useState(false);
  const [lowOk, setLowOk] = useState(false);
  const [reason, setReason] = useState('');
  const [mappingFor, setMappingFor] = useState<{ customerId: number; customerName: string } | null>(null);

  const show = useCallback((d: PaymentDetail) => {
    setDetail(d);
    setForm(toForm(d));
    setOverOk(false);
    setUnderOk(false);
    setLowOk(false);
    setAmountError(null);
  }, []);

  useEffect(() => {
    let live = true;
    setDetail(null);
    setError(null);
    setNotice(null);
    setImageFailed(false);
    setMappingFor(null);
    api
      .detail(id)
      .then((d) => live && show(d))
      .catch((e: Error) => live && setError(e.message));
    return () => {
      live = false;
    };
  }, [id, show]);

  /** Runs one change. A 409 means the payment moved on, so the latest version is loaded again. */
  async function mutate(action: (d: PaymentDetail) => Promise<PaymentDetail>, done: string,
                        conflict?: (e: ApiError) => string): Promise<PaymentDetail | null> {
    if (!detail) return null;
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      const updated = await action(detail);
      show(updated);
      setNotice(done);
      return updated;
    } catch (e) {
      const err = e as Error;
      setError(err instanceof ApiError && err.status === 409 && conflict ? conflict(err) : err.message);
      if (err instanceof ApiError && err.status === 409) {
        try {
          show(await api.detail(id));
        } catch (reloadError) {
          setError((reloadError as Error).message);
        }
      }
      return null;
    } finally {
      setBusy(false);
    }
  }

  async function linkInvoice(invoiceId: number, amount: string) {
    const updated = await mutate((x) => api.link(x.id, { version: x.version, invoiceId, amount }), 'Invoice linked.');
    if (!updated) return;
    const allocation = updated.proposal?.allocations.find((a) => a.paymentId === updated.id)
      ?? updated.proposal?.allocations[0];
    if (allocation) setMappingFor({ customerId: allocation.customerId, customerName: allocation.customerName });
  }

  if (!detail || !form) {
    return (
      <main className="detail">
        <div role="alert" aria-live="assertive" className="errors">{error}</div>
        {!error && <p className="notice">Loading...</p>}
        <Link to="/">Back to the queue</Link>
      </main>
    );
  }

  const d = detail;
  const editable = d.status === 'NEW' || d.status === 'PROPOSED' || d.status === 'UNMATCHED';
  const open = d.status === 'NEW' || d.status === 'PROPOSED';
  const original = toForm(d);
  const changed = FIELD_KEYS.filter((k) => form[k] !== original[k]);
  const dirty = changed.length > 0;
  const need = neededConfirmations(d);
  const low = d.lowConfidenceFields;
  const canReopen = d.status === 'APPROVED' || (d.status === 'UNMATCHED' && d.unmatchedByDecision);

  const blockers: string[] = [];
  if (d.needsManualEntry) blockers.push('Fill in and save the missing fields first.');
  if (dirty) blockers.push('Save your changes first.');
  if (!d.proposal || d.proposal.allocations.length === 0) blockers.push('Link at least one invoice first.');
  if (need.overpayment && !overOk) blockers.push('Confirm the overpayment.');
  if (need.underpayment && !underOk) blockers.push('Confirm the underpayment.');
  if (low.length > 0 && !lowOk) blockers.push('Check the low confidence fields.');

  function save() {
    const edit: EditRequest = { version: d.version };
    for (const k of changed) edit[k as FieldKey] = form![k];
    if (changed.includes('amount') && form!.amount.trim() !== '' && parseAmount(form!.amount) === null) {
      setAmountError('Amount must be digits with at most four decimals.');
      return;
    }
    if (changed.includes('amount')) edit.amount = form!.amount.trim();
    void mutate((x) => api.save(x.id, { ...edit, version: x.version }), 'Changes saved.',
      () => 'This payment was changed by someone else. The latest version has been loaded.');
  }

  async function skip() {
    setError(null);
    try {
      const page = await api.queue(d.status, 0, 200);
      const ids = page.content.map((r) => r.id);
      const next = ids[ids.indexOf(d.id) + 1];
      navigate(next === undefined ? `/?status=${d.status}` : `/payments/${next}`);
    } catch (e) {
      setError((e as Error).message);
    }
  }

  function markUnmatched() {
    if (!window.confirm('Mark this payment as unmatched? It leaves the review queue.')) return;
    void mutate((x) => api.unmatched(x.id, x.version, reason.trim()), 'Marked as unmatched.');
  }

  return (
    <main className="detail">
      <p><Link to="/">Back to the queue</Link></p>
      <h1>Payment {d.id}</h1>
      <p className="meta">
        <span className="badge">{d.status}</span>
        {d.needsManualEntry && <span className="flag">Needs manual entry</span>}
        {d.approvedBy && <span className="muted"> approved by {d.approvedBy}</span>}
      </p>
      <div role="alert" aria-live="assertive" className="errors">{error}</div>
      <div role="status" aria-live="polite" className="notice">{notice}</div>
      <div className="panes">
        <section className="image-pane" aria-label="Check image">
          {d.imageUrl && !imageFailed ? (
            <img src={`/api/review/payments/${d.id}/image`} alt={`Check image for payment ${d.id}`}
                 onError={() => setImageFailed(true)} />
          ) : (
            <p className="notice">{d.imageUrl ? 'image not available' : 'There is no check image for this payment.'}</p>
          )}
        </section>
        <div className="work-pane">
          <DifferenceBanner detail={d} />
          <section aria-label="Payment fields">
            <h2>Payment</h2>
            <PaymentFields detail={d} values={form} editable={editable} amountError={amountError}
                           onChange={(k, v) => setForm({ ...form, [k]: v })} />
            {editable && (
              <button type="button" disabled={busy || !dirty} onClick={save}>Save changes</button>
            )}
          </section>
          <ProposalPanel detail={d} busy={busy}
                         onUnlink={(inv) => void mutate((x) => api.unlink(x.id, inv, x.version), 'Invoice unlinked.')}
                         onLink={(inv, amount) => void linkInvoice(inv, amount)} />
          {mappingFor && (
            <MappingPrompt paymentId={d.id} customerId={mappingFor.customerId} customerName={mappingFor.customerName}
                           payer={d.payer} micr={d.micr} onClose={() => setMappingFor(null)} />
          )}
          <section aria-label="Decision" className="actions">
            <h2>Decision</h2>
            {open && need.overpayment && (
              <label className="check">
                <input type="checkbox" checked={overOk} onChange={(e) => setOverOk(e.target.checked)} />
                I confirm the overpayment: the excess is not applied to any invoice
              </label>
            )}
            {open && need.underpayment && (
              <label className="check">
                <input type="checkbox" checked={underOk} onChange={(e) => setUnderOk(e.target.checked)} />
                I confirm the underpayment: an invoice stays partly open
              </label>
            )}
            {open && low.length > 0 && (
              <label className="check">
                <input type="checkbox" checked={lowOk} onChange={(e) => setLowOk(e.target.checked)} />
                I have checked the low confidence fields: {low.join(', ')}
              </label>
            )}
            {open && (
              <>
                {blockers.length > 0 && <p id="approve-hint" className="muted">{blockers.join(' ')}</p>}
                <button type="button" className="primary" aria-describedby={blockers.length ? 'approve-hint' : undefined}
                        disabled={busy || blockers.length > 0}
                        onClick={() => void mutate((x) => api.approve(x.id, {
                          version: x.version,
                          confirmOverpayment: need.overpayment && overOk,
                          confirmUnderpayment: need.underpayment && underOk,
                          acknowledgeLowConfidence: low.length > 0 && lowOk,
                        }), 'Approved.')}>Approve</button>
              </>
            )}
            {canReopen && (
              <button type="button" disabled={busy} onClick={() => void mutate((x) => api.reopen(x.id, x.version), 'Reopened.')}>Reopen</button>
            )}
            <button type="button" disabled={busy} onClick={() => void skip()}>Skip</button>
            {open && (
              <div className="unmatched">
                <div className="field">
                  <label htmlFor="reason">Reason (optional)</label>
                  <input id="reason" maxLength={500} value={reason} onChange={(e) => setReason(e.target.value)} />
                </div>
                <button type="button" disabled={busy} onClick={markUnmatched}>Mark unmatched</button>
              </div>
            )}
            {d.status === 'EXPORTED' && <p className="muted">This payment was exported and cannot be changed here.</p>}
          </section>
        </div>
      </div>
    </main>
  );
}
