package com.openreconcile.review;

import com.openreconcile.audit.MatchEvent;
import com.openreconcile.audit.MatchHistoryRecorder;
import com.openreconcile.domain.Invoice;
import com.openreconcile.domain.Payment;
import com.openreconcile.domain.PaymentSource;
import com.openreconcile.matching.MatchClassifier;
import com.openreconcile.matching.MatchResult;
import com.openreconcile.matching.ProposalStore;
import com.openreconcile.review.ReviewData.Group;
import com.openreconcile.review.ReviewData.InvoiceRow;
import com.openreconcile.review.ReviewData.PaymentRow;
import com.openreconcile.review.ReviewModels.LinkRequest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Links and unlinks invoices of one payment. A link by a person creates the proposal when there is none and
 * flags it {@code edited} (every link and unlink does, also on a proposal the system made), so the matching job never replaces or refreshes it. The case and difference are recomputed with
 * {@link MatchClassifier} after every change.
 *
 * <p><b>Rules for a link.</b> The amount is above zero (4 decimals at most), not above the invoice's current
 * remaining, and the allocations of the payment together stay within the payment amount. Linking an invoice that
 * is already linked replaces that allocation. Other proposals may also point at the invoice (contested): that is
 * allowed, the first approval wins and the others are refused with a clear message.
 *
 * <p><b>Several payments.</b> A MULTI_PAYMENT proposal belongs to all its payments. Linking or unlinking on one
 * of them would silently change the others, so both are refused with 409. The reviewer marks one of the payments
 * unmatched or edits it, which sends all of them back to NEW, and links again.
 */
@Component
class ReviewLinks {
    private final JdbcTemplate jdbc;
    private final ReviewData data;
    private final MatchClassifier classifier;
    private final ProposalStore store;
    private final MatchHistoryRecorder history;

    ReviewLinks(JdbcTemplate jdbc, ReviewData data, MatchClassifier classifier, ProposalStore store,
                MatchHistoryRecorder history) {
        this.jdbc = jdbc;
        this.data = data;
        this.classifier = classifier;
        this.store = store;
        this.history = history;
    }

    private static ReviewException sharedRefusal() {
        return ReviewException.conflict("MULTI_PAYMENT", "this payment is part of a proposal that covers several payments,"
                + " a link or unlink would change the others too. Mark one of the payments unmatched or edit it to send"
                + " them all back to NEW, then link again");
    }

    void link(long id, LinkRequest r, String actor) {
        if (r == null || r.invoiceId() == null) throw ReviewException.badRequest("invoiceId is required");
        BigDecimal amount = ReviewEdits.checkAmount(r.amount());
        Group g = data.lock(id);
        PaymentRow p = g.self();
        ReviewData.checkVersion(p, r.version());
        if (!p.status().equals("NEW") && !p.status().equals("PROPOSED")) {
            throw ReviewException.conflict("ILLEGAL_STATE", "payment " + id + " is " + p.status().toLowerCase() + ", only new or proposed payments can be linked");
        }
        if (!p.proposable() || p.needsManualEntry() || p.returnEntry()) {
            throw ReviewException.conflict("ILLEGAL_STATE", "payment " + id + " cannot be matched to invoices (return, debit or unreadable amount)");
        }
        if (g.shared()) throw sharedRefusal();

        Map<Long, BigDecimal> existing = allocations(id, g.proposalId());
        TreeSet<Long> toLock = new TreeSet<>(existing.keySet());
        toLock.add(r.invoiceId());
        TreeMap<Long, InvoiceRow> invoices = data.lockInvoices(toLock);
        InvoiceRow inv = invoices.get(r.invoiceId());
        if (inv == null) throw ReviewException.notFound("invoice " + r.invoiceId() + " not found");
        if (!inv.currency().equals(p.currency())) {
            throw ReviewException.conflict("CURRENCY", "invoice " + inv.number() + " is in " + inv.currency()
                    + " but the payment is in " + p.currency() + ", the currency must be the same");
        }
        if (inv.remaining().signum() <= 0) {
            throw ReviewException.conflict("INVOICE_PAID", "invoice " + inv.number() + " has nothing left to pay");
        }
        if (amount.compareTo(inv.remaining()) > 0) {
            throw ReviewException.conflict("OVER_ALLOCATED", "the amount " + amount.toPlainString() + " is above the remaining "
                    + inv.remaining().toPlainString() + " of invoice " + inv.number());
        }
        BigDecimal others = BigDecimal.ZERO;
        for (Map.Entry<Long, BigDecimal> e : existing.entrySet()) {
            if (e.getKey() != r.invoiceId().longValue()) others = others.add(e.getValue());
        }
        if (others.add(amount).compareTo(p.amount()) > 0) {
            throw ReviewException.conflict("OVER_ALLOCATED", "the allocations would be " + others.add(amount).toPlainString()
                    + " but the payment is only " + p.amount().toPlainString());
        }

        boolean created = g.proposalId() == null;
        long proposalId;
        String oldCase = null;
        if (created) {
            proposalId = jdbc.queryForObject("INSERT INTO proposal(match_case, difference, confidence, warning, edited, evidence, fingerprint)"
                    + " VALUES ('UNMATCHED', 0, 1.0, false, true, 'linked by a reviewer', 'pending') RETURNING id", Long.class);
            jdbc.update("INSERT INTO proposal_payment(proposal_id, payment_id) VALUES (?, ?)", proposalId, id);
            jdbc.update("UPDATE payment SET status = 'PROPOSED' WHERE id = ?", id);
        } else {
            proposalId = g.proposalId();
            oldCase = jdbc.queryForObject("SELECT match_case FROM proposal WHERE id = ?", String.class, proposalId);
        }
        BigDecimal oldAmount = existing.get(r.invoiceId());
        if (oldAmount == null) {
            jdbc.update("INSERT INTO allocation(payment_id, invoice_id, amount, status, proposal_id) VALUES (?, ?, ?, 'PROPOSED', ?)",
                    id, r.invoiceId(), amount, proposalId);
        } else {
            jdbc.update("UPDATE allocation SET amount = ? WHERE payment_id = ? AND invoice_id = ? AND proposal_id = ?",
                    amount, id, r.invoiceId(), proposalId);
        }
        existing.put(r.invoiceId(), amount);
        TreeMap<Long, InvoiceRow> all = new TreeMap<>(invoices);
        String newCase = recompute(p, proposalId, existing.keySet(), all);
        jdbc.update("UPDATE payment SET version = version + 1 WHERE id = ?", id);
        store.refreshContested(existing.keySet());
        store.refreshFingerprint(proposalId);

        Map<String, Object> d = new LinkedHashMap<>();
        d.put("invoiceId", r.invoiceId());
        d.put("invoiceNumber", inv.number());
        d.put("amount", ReviewData.change(oldAmount == null ? null : oldAmount.toPlainString(), amount.toPlainString()));
        d.put("matchCase", ReviewData.change(oldCase, newCase));
        d.put("status", ReviewData.change(p.status(), "PROPOSED"));
        data.audit(actor, "REVIEW_LINK", id, d);
        Map<String, Object> extras = new LinkedHashMap<>();
        extras.put("action", created ? "created" : "updated");
        extras.put("invoiceId", r.invoiceId());
        extras.put("invoiceNumber", inv.number());
        extras.put("amount", amount.toPlainString());
        if (oldAmount != null) extras.put("previousAmount", oldAmount.toPlainString());
        extras.put("matchCase", newCase);
        history.record(proposalId, MatchEvent.LINKED, actor, "REVIEWER", extras);
    }

    void unlink(long id, long invoiceId, Long version, String actor) {
        Group g = data.lock(id);
        PaymentRow p = g.self();
        ReviewData.checkVersion(p, version);
        if (!p.status().equals("PROPOSED") || g.proposalId() == null) {
            throw ReviewException.conflict("ILLEGAL_STATE", "payment " + id + " has no proposed invoices to unlink (status "
                    + p.status().toLowerCase() + ")");
        }
        if (g.shared()) throw sharedRefusal();
        Map<Long, BigDecimal> existing = allocations(id, g.proposalId());
        TreeMap<Long, InvoiceRow> invoices = data.lockInvoices(new TreeSet<>(existing.keySet()));
        BigDecimal removed = existing.remove(invoiceId);
        if (removed == null) throw ReviewException.notFound("invoice " + invoiceId + " is not linked to payment " + id);
        jdbc.update("DELETE FROM allocation WHERE payment_id = ? AND invoice_id = ? AND proposal_id = ?", id, invoiceId, g.proposalId());

        String oldCase = jdbc.queryForObject("SELECT match_case FROM proposal WHERE id = ?", String.class, g.proposalId());
        String newCase;
        String newStatus;
        List<Long> touched = new ArrayList<>(existing.keySet());
        touched.add(invoiceId);
        Map<String, Object> extras = new LinkedHashMap<>();
        extras.put("invoiceId", invoiceId);
        InvoiceRow inv = invoices.get(invoiceId);
        extras.put("invoiceNumber", inv == null ? null : inv.number());
        extras.put("amount", removed.toPlainString());
        if (existing.isEmpty()) {
            extras.put("result", "payment sent back to NEW");
            history.record(g.proposalId(), MatchEvent.UNLINKED, actor, "REVIEWER", extras);
            data.dropProposal(g.proposalId(), List.of(id));
            newCase = null;
            newStatus = "NEW";
        } else {
            newCase = recompute(p, g.proposalId(), existing.keySet(), invoices);
            jdbc.update("UPDATE proposal SET edited = true WHERE id = ?", g.proposalId());
            store.refreshFingerprint(g.proposalId());
            newStatus = "PROPOSED";
            extras.put("matchCase", newCase);
            history.record(g.proposalId(), MatchEvent.UNLINKED, actor, "REVIEWER", extras);
        }
        jdbc.update("UPDATE payment SET version = version + 1 WHERE id = ?", id);
        store.refreshContested(touched);

        Map<String, Object> d = new LinkedHashMap<>();
        d.put("invoiceId", invoiceId);
        d.put("invoiceNumber", inv == null ? null : inv.number());
        d.put("amount", removed.toString());
        d.put("matchCase", ReviewData.change(oldCase, newCase));
        d.put("status", ReviewData.change(p.status(), newStatus));
        data.audit(actor, "REVIEW_UNLINK", id, d);
    }

    private Map<Long, BigDecimal> allocations(long paymentId, Long proposalId) {
        Map<Long, BigDecimal> m = new TreeMap<>();
        if (proposalId == null) return m;
        jdbc.query("SELECT invoice_id, amount FROM allocation WHERE payment_id = ? AND proposal_id = ?", rs -> {
            m.merge(rs.getLong(1), rs.getBigDecimal(2), BigDecimal::add);
        }, paymentId, proposalId);
        return m;
    }

    /** Classifies the payment against the remaining of the linked invoices and stores case, difference and the warning flag. */
    private String recompute(PaymentRow p, long proposalId, Iterable<Long> invoiceIds, Map<Long, InvoiceRow> rows) {
        Payment pay = new Payment(PaymentSource.valueOf(p.source()), p.amount(), p.currency(), p.date());
        List<Invoice> list = new ArrayList<>();
        for (Long invId : invoiceIds) {
            InvoiceRow row = rows.get(invId);
            Invoice i = new Invoice(row.customerId(), row.number(), row.amount(), row.currency(), LocalDate.EPOCH, LocalDate.EPOCH);
            i.setRemaining(row.remaining());
            list.add(i);
        }
        MatchResult result = classifier.classify(pay, list);
        boolean warning = result.matchCase() == com.openreconcile.matching.MatchCase.SPLIT && result.difference().signum() != 0;
        jdbc.update("UPDATE proposal SET edited = true, match_case = ?, difference = ?, warning = ?, evidence = CASE WHEN evidence LIKE '%edited by a reviewer%'"
                        + " THEN evidence WHEN evidence = '' THEN 'edited by a reviewer' ELSE evidence || E'\\n' || 'edited by a reviewer' END"
                        + " WHERE id = ?", result.matchCase().name(), result.difference(), warning, proposalId);
        return result.matchCase().name();
    }
}
