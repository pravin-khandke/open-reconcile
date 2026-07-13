package com.openreconcile.review;

import com.openreconcile.admin.SettingKey;
import com.openreconcile.admin.SettingsService;
import com.openreconcile.audit.MatchEvent;
import com.openreconcile.audit.MatchHistoryRecorder;
import com.openreconcile.matching.ProposalStore;
import com.openreconcile.review.ReviewData.Group;
import com.openreconcile.review.ReviewData.InvoiceRow;
import com.openreconcile.review.ReviewData.PaymentRow;
import com.openreconcile.review.ReviewModels.ApproveRequest;
import com.openreconcile.review.ReviewModels.UnmatchedRequest;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The decisions of a reviewer: approve, reopen and mark unmatched. Nothing here exports anything.
 *
 * <p><b>Approve.</b> One transaction. The payments of the proposal are locked ascending by id, then the invoices
 * ascending by id, and everything is checked again under those locks: all payments PROPOSED, none needs manual
 * entry, low confidence fields acknowledged, every payment has allocations, every invoice still has at least the
 * allocated amount left (so a second approval for a contested invoice is refused and the remaining never goes
 * below zero). An allocation sum equal to the payment amount (within AMOUNT_TOLERANCE) needs no confirmation. A
 * payment larger than its allocations needs {@code confirmOverpayment}. An invoice that keeps more than the
 * tolerance after the allocations needs {@code confirmUnderpayment}. A MULTI_PAYMENT proposal is approved for all
 * its payments together or not at all.
 *
 * <p><b>Reopen.</b> From APPROVED, atomically for all payments of the proposal: the invoice remaining is given
 * back, the confirmed allocations go back to PROPOSED (the proposal is kept, so the reviewer can change links and
 * approve again) and the payments are PROPOSED again. EXPORTED is refused. A payment the reviewer marked unmatched
 * goes back to NEW. A system UNMATCHED (return, debit) cannot be reopened.
 */
@Component
class ReviewDecisions {
    private final JdbcTemplate jdbc;
    private final ReviewData data;
    private final SettingsService settings;
    private final ProposalStore store;
    private final MatchHistoryRecorder history;

    ReviewDecisions(JdbcTemplate jdbc, ReviewData data, SettingsService settings, ProposalStore store,
                    MatchHistoryRecorder history) {
        this.jdbc = jdbc;
        this.data = data;
        this.settings = settings;
        this.store = store;
        this.history = history;
    }

    private record Alloc(long paymentId, long invoiceId, BigDecimal amount) {}

    private List<Alloc> allocations(long proposalId, String status) {
        return jdbc.query("SELECT payment_id, invoice_id, amount FROM allocation WHERE proposal_id = ? AND status = ?"
                        + " ORDER BY payment_id, invoice_id", (rs, n) -> new Alloc(rs.getLong(1), rs.getLong(2), rs.getBigDecimal(3)),
                proposalId, status);
    }

    private static boolean yes(Boolean b) {
        return Boolean.TRUE.equals(b);
    }

    void approve(long id, ApproveRequest r, String actor) {
        ApproveRequest req = r == null ? new ApproveRequest(null, null, null, null) : r;
        Group g = data.lock(id);
        PaymentRow self = g.self();
        ReviewData.checkVersion(self, req.version());
        if (!self.status().equals("PROPOSED")) {
            throw ReviewException.conflict("ILLEGAL_STATE", "payment " + id + " is " + self.status().toLowerCase(Locale.ROOT)
                    + ", only a proposed payment can be approved");
        }
        if (g.proposalId() == null) throw ReviewException.conflict("ILLEGAL_STATE", "payment " + id + " has no proposal to approve");
        List<String> lowNotes = new ArrayList<>();
        for (PaymentRow p : g.payments().values()) {
            if (!p.status().equals("PROPOSED")) {
                throw ReviewException.conflict("ILLEGAL_STATE", "payment " + p.id() + " of the same proposal is "
                        + p.status().toLowerCase(Locale.ROOT) + ", the proposal cannot be approved");
            }
            if (p.needsManualEntry()) {
                throw ReviewException.conflict("MANUAL_ENTRY", "payment " + p.id() + " still needs manual entry of its amount or date");
            }
            List<String> low = ReviewData.stringList(p.ocrConfidence(), "low");
            if (!low.isEmpty()) lowNotes.add("payment " + p.id() + ": " + String.join(", ", low));
        }
        if (!lowNotes.isEmpty() && !yes(req.acknowledgeLowConfidence())) {
            throw ReviewException.conflict("LOW_CONFIDENCE", "low confidence fields were not checked (" + String.join("; ", lowNotes)
                    + "), compare them with the check image and send acknowledgeLowConfidence=true");
        }
        long proposalId = g.proposalId();
        List<Alloc> allocs = allocations(proposalId, "PROPOSED");
        Map<Long, BigDecimal> perPayment = new TreeMap<>();
        Map<Long, BigDecimal> perInvoice = new TreeMap<>();
        for (Alloc a : allocs) {
            perPayment.merge(a.paymentId(), a.amount(), BigDecimal::add);
            perInvoice.merge(a.invoiceId(), a.amount(), BigDecimal::add);
        }
        for (PaymentRow p : g.payments().values()) {
            if (!perPayment.containsKey(p.id())) {
                throw ReviewException.conflict("NO_ALLOCATION", "payment " + p.id() + " has no invoice allocated");
            }
        }
        TreeMap<Long, InvoiceRow> invoices = data.lockInvoices(perInvoice.keySet());
        BigDecimal tolerance = settings.getDecimal(SettingKey.AMOUNT_TOLERANCE);
        for (Alloc a : allocs) {
            InvoiceRow inv = invoices.get(a.invoiceId());
            if (inv == null) throw ReviewException.conflict("INVOICE_GONE", "invoice " + a.invoiceId() + " does not exist any more");
            if (!inv.currency().equals(g.payments().get(a.paymentId()).currency())) {
                throw ReviewException.conflict("CURRENCY", "invoice " + inv.number() + " is in " + inv.currency()
                        + ", the payment is in " + g.payments().get(a.paymentId()).currency());
            }
        }
        for (Map.Entry<Long, BigDecimal> e : perInvoice.entrySet()) {
            InvoiceRow inv = invoices.get(e.getKey());
            if (e.getValue().compareTo(inv.remaining()) > 0) {
                throw ReviewException.conflict("INVOICE_EXHAUSTED", "invoice " + inv.number() + " has only " + inv.remaining().toPlainString()
                        + " left but this approval needs " + e.getValue().toPlainString()
                        + ", it was probably approved for another payment");
            }
        }
        BigDecimal over = BigDecimal.ZERO;
        for (PaymentRow p : g.payments().values()) {
            BigDecimal diff = p.amount().subtract(perPayment.get(p.id()));
            if (diff.compareTo(tolerance) > 0) over = over.add(diff);
            else if (diff.negate().compareTo(tolerance) > 0) {
                throw ReviewException.conflict("OVER_ALLOCATED", "the allocations of payment " + p.id() + " exceed its amount by "
                        + diff.negate().toPlainString());
            }
        }
        BigDecimal under = BigDecimal.ZERO;
        for (Map.Entry<Long, BigDecimal> e : perInvoice.entrySet()) {
            BigDecimal left = invoices.get(e.getKey()).remaining().subtract(e.getValue());
            if (left.compareTo(tolerance) > 0) under = under.add(left);
        }
        List<String> missing = new ArrayList<>();
        if (over.signum() > 0 && !yes(req.confirmOverpayment())) {
            missing.add("overpayment of " + over.toPlainString() + " is not allocated to any invoice, confirm it with confirmOverpayment=true");
        }
        if (under.signum() > 0 && !yes(req.confirmUnderpayment())) {
            missing.add("underpayment of " + under.toPlainString() + " stays open on the invoice, confirm it with confirmUnderpayment=true");
        }
        if (!missing.isEmpty()) {
            throw ReviewException.conflict("UNCONFIRMED_DIFFERENCE", "the payment does not match the invoice exactly: " + String.join("; ", missing));
        }

        // ---- all checks passed under the locks: apply
        jdbc.update("UPDATE allocation SET status = 'CONFIRMED' WHERE proposal_id = ? AND status = 'PROPOSED'", proposalId);
        Map<Long, Map<String, Object>> invoiceChanges = new LinkedHashMap<>();
        for (Map.Entry<Long, BigDecimal> e : perInvoice.entrySet()) {
            InvoiceRow inv = invoices.get(e.getKey());
            BigDecimal now = inv.remaining().subtract(e.getValue());
            int n = jdbc.update("UPDATE invoice SET remaining = ? WHERE id = ? AND remaining >= ?", now, inv.id(), e.getValue());
            if (n != 1 || now.signum() < 0) throw ReviewException.conflict("INVOICE_EXHAUSTED", "invoice " + inv.number() + " cannot go below zero");
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("invoiceId", inv.id());
            c.put("invoiceNumber", inv.number());
            c.put("remaining", ReviewData.change(inv.remaining().toPlainString(), now.toPlainString()));
            invoiceChanges.put(inv.id(), c);
        }
        for (PaymentRow p : g.payments().values()) {
            jdbc.update("UPDATE payment SET status = 'APPROVED', approved_by = ?, approved_at = now(), version = version + 1 WHERE id = ?",
                    actor, p.id());
        }
        // a confirmed proposal competes with nobody any more
        jdbc.update("UPDATE proposal SET confirmed_at = now(), confirmed_by = ?, contested = false,"
                + " evidence = regexp_replace(evidence, '(^|\\n)contested: [^\\n]*', '', 'g') WHERE id = ?", actor, proposalId);
        store.refreshContested(perInvoice.keySet());

        Map<String, Object> historyExtras = new LinkedHashMap<>();
        historyExtras.put("confirmedOverpayment", yes(req.confirmOverpayment()) && over.signum() > 0);
        historyExtras.put("confirmedUnderpayment", yes(req.confirmUnderpayment()) && under.signum() > 0);
        historyExtras.put("acknowledgedLowConfidence", !lowNotes.isEmpty());
        historyExtras.put("overpayment", over.toPlainString());
        historyExtras.put("underpayment", under.toPlainString());
        historyExtras.put("invoices", new ArrayList<>(invoiceChanges.values()));
        history.record(proposalId, MatchEvent.APPROVED, actor, "REVIEWER", historyExtras);

        for (PaymentRow p : g.payments().values()) {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("status", ReviewData.change("PROPOSED", "APPROVED"));
            List<Map<String, Object>> list = new ArrayList<>();
            for (Alloc a : allocs) {
                if (a.paymentId() == p.id()) list.add(Map.of("invoiceId", a.invoiceId(), "amount", a.amount().toPlainString()));
            }
            d.put("allocations", list);
            d.put("invoices", new ArrayList<>(invoiceChanges.values()));
            d.put("confirmedOverpayment", yes(req.confirmOverpayment()) && over.signum() > 0);
            d.put("confirmedUnderpayment", yes(req.confirmUnderpayment()) && under.signum() > 0);
            d.put("acknowledgedLowConfidence", !lowNotes.isEmpty());
            data.audit(actor, "REVIEW_APPROVE", p.id(), d);
        }
        for (Map<String, Object> c : invoiceChanges.values()) {
            data.auditInvoice(actor, "REVIEW_INVOICE_REMAINING", (Long) c.get("invoiceId"),
                    Map.of("remaining", c.get("remaining"), "payment", id));
        }
    }

    void reopen(long id, Long version, String actor) {
        Group g = data.lock(id);
        PaymentRow self = g.self();
        ReviewData.checkVersion(self, version);
        if (self.status().equals("UNMATCHED") && self.unmatchedByDecision()) {
            jdbc.update("UPDATE payment SET status = 'NEW', unmatched_by_decision = false, unmatched_reason = NULL,"
                    + " version = version + 1 WHERE id = ?", id);
            history.recordPayment(id, MatchEvent.REOPENED, actor, "REVIEWER",
                    Map.of("previousStatus", "UNMATCHED"));
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("status", ReviewData.change("UNMATCHED", "NEW"));
            data.audit(actor, "REVIEW_REOPEN", id, d);
            return;
        }
        for (PaymentRow p : g.payments().values()) {
            if (p.status().equals("EXPORTED")) {
                throw ReviewException.conflict("EXPORTED", "payment " + p.id() + " was already exported and can no longer be reopened");
            }
        }
        if (!self.status().equals("APPROVED")) {
            throw ReviewException.conflict("ILLEGAL_STATE", "payment " + id + " is " + self.status().toLowerCase(Locale.ROOT)
                    + ", only approved payments or payments marked unmatched by a reviewer can be reopened");
        }
        for (PaymentRow p : g.payments().values()) {
            if (!p.status().equals("APPROVED")) {
                throw ReviewException.conflict("ILLEGAL_STATE", "payment " + p.id() + " of the same proposal is "
                        + p.status().toLowerCase(Locale.ROOT) + ", the proposal cannot be reopened");
            }
        }
        List<Long> paymentIds = new ArrayList<>(g.payments().keySet());
        List<Alloc> confirmed = new ArrayList<>();
        data.queryIds("SELECT payment_id, invoice_id, amount FROM allocation WHERE payment_id = ANY(?) AND status = 'CONFIRMED'"
                + " ORDER BY payment_id, invoice_id", paymentIds, rs -> {
                    confirmed.add(new Alloc(rs.getLong(1), rs.getLong(2), rs.getBigDecimal(3)));
                });
        Map<Long, BigDecimal> perInvoice = new TreeMap<>();
        for (Alloc a : confirmed) perInvoice.merge(a.invoiceId(), a.amount(), BigDecimal::add);
        TreeMap<Long, InvoiceRow> invoices = data.lockInvoices(perInvoice.keySet());
        Map<Long, Map<String, Object>> invoiceChanges = new LinkedHashMap<>();
        for (Map.Entry<Long, BigDecimal> e : perInvoice.entrySet()) {
            InvoiceRow inv = invoices.get(e.getKey());
            if (inv == null) continue;
            BigDecimal now = inv.remaining().add(e.getValue());
            if (now.compareTo(inv.amount()) > 0) {
                throw ReviewException.conflict("INCONSISTENT", "reopening would put the remaining of invoice " + inv.number()
                        + " above its amount, check the invoice data");
            }
            jdbc.update("UPDATE invoice SET remaining = ? WHERE id = ?", now, inv.id());
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("invoiceId", inv.id());
            c.put("invoiceNumber", inv.number());
            c.put("remaining", ReviewData.change(inv.remaining().toPlainString(), now.toPlainString()));
            invoiceChanges.put(inv.id(), c);
        }
        String newStatus;
        if (g.proposalId() != null) {
            int flipped = jdbc.update("UPDATE allocation SET status = 'PROPOSED' WHERE proposal_id = ? AND status = 'CONFIRMED'", g.proposalId());
            if (flipped != confirmed.size()) {
                throw ReviewException.conflict("INCONSISTENT", "the confirmed allocations of these payments do not all belong to"
                        + " proposal " + g.proposalId() + ", check the data before reopening");
            }
            jdbc.update("UPDATE proposal SET confirmed_at = NULL, confirmed_by = NULL WHERE id = ?", g.proposalId());
            newStatus = "PROPOSED";
        } else {
            // no proposal row any more: the allocations cannot be shown for review, so the payment starts over
            data.updateIds("DELETE FROM allocation WHERE payment_id = ANY(?) AND status = 'CONFIRMED'", paymentIds);
            newStatus = "NEW";
        }
        for (PaymentRow p : g.payments().values()) {
            jdbc.update("UPDATE payment SET status = ?, approved_by = NULL, approved_at = NULL, version = version + 1 WHERE id = ?",
                    newStatus, p.id());
        }
        if (g.proposalId() != null) store.refreshFingerprint(g.proposalId());
        store.refreshContested(perInvoice.keySet());
        Map<String, Object> historyExtras = new LinkedHashMap<>();
        historyExtras.put("previousStatus", "APPROVED");
        historyExtras.put("resultStatus", newStatus);
        historyExtras.put("invoices", new ArrayList<>(invoiceChanges.values()));
        if (g.proposalId() != null) {
            history.record(g.proposalId(), MatchEvent.REOPENED, actor, "REVIEWER", historyExtras);
        } else {
            history.recordPayment(id, MatchEvent.REOPENED, actor, "REVIEWER", historyExtras);
        }
        for (PaymentRow p : g.payments().values()) {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("status", ReviewData.change("APPROVED", newStatus));
            d.put("invoices", new ArrayList<>(invoiceChanges.values()));
            data.audit(actor, "REVIEW_REOPEN", p.id(), d);
        }
        for (Map<String, Object> c : invoiceChanges.values()) {
            data.auditInvoice(actor, "REVIEW_INVOICE_REMAINING", (Long) c.get("invoiceId"), Map.of("remaining", c.get("remaining"), "payment", id));
        }
    }

    void unmatched(long id, UnmatchedRequest r, String actor) {
        UnmatchedRequest req = r == null ? new UnmatchedRequest(null, null) : r;
        String reason = ReviewEdits.text("reason", req.reason(), 500);
        Group g = data.lock(id);
        PaymentRow p = g.self();
        ReviewData.checkVersion(p, req.version());
        if (!p.status().equals("NEW") && !p.status().equals("PROPOSED")) {
            throw ReviewException.conflict("ILLEGAL_STATE", "payment " + id + " is " + p.status().toLowerCase(Locale.ROOT)
                    + ", only new or proposed payments can be marked unmatched");
        }
        Map<String, Object> historyExtras = new LinkedHashMap<>();
        historyExtras.put("reason", reason);
        historyExtras.put("unmatchedPaymentId", id);
        historyExtras.put("previousStatus", p.status());
        if (g.proposalId() != null) {
            history.record(g.proposalId(), MatchEvent.UNMATCHED, actor, "REVIEWER", historyExtras);
            List<Long> ids = new ArrayList<>(g.payments().keySet());
            List<Long> invoices = data.dropProposal(g.proposalId(), ids);
            ids.remove(Long.valueOf(id));
            if (!ids.isEmpty()) data.bump(ids);
            for (Long other : ids) {
                Map<String, Object> d = new LinkedHashMap<>();
                d.put("status", ReviewData.change("PROPOSED", "NEW"));
                d.put("because", "payment " + id + " of the same proposal was marked unmatched");
                data.audit(actor, "REVIEW_PROPOSAL_DROPPED", other, d);
            }
            store.refreshContested(invoices);
        }
        jdbc.update("UPDATE payment SET status = 'UNMATCHED', unmatched_by_decision = true, unmatched_reason = ?,"
                + " version = version + 1 WHERE id = ?", reason, id);
        if (g.proposalId() == null) {
            history.recordPayment(id, MatchEvent.UNMATCHED, actor, "REVIEWER", historyExtras);
        }
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("status", ReviewData.change(p.status(), "UNMATCHED"));
        d.put("reason", reason);
        data.audit(actor, "REVIEW_UNMATCHED", id, d);
    }
}
