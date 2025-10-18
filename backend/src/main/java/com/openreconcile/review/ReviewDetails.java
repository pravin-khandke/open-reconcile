package com.openreconcile.review;

import com.openreconcile.domain.PaymentSource;
import com.openreconcile.domain.PaymentStatus;
import com.openreconcile.review.PaymentDetail.AllocationView;
import com.openreconcile.review.PaymentDetail.ProposalView;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Read side of the review: the queue and the detail of one payment. */
@Component
class ReviewDetails {
    static final int DEFAULT_SIZE = 50;
    static final int MAX_SIZE = 200;
    private static final String LOW_COUNT = "CASE WHEN jsonb_typeof(p.ocr_confidence -> 'low') = 'array'"
            + " THEN jsonb_array_length(p.ocr_confidence -> 'low') ELSE 0 END";

    private final JdbcTemplate jdbc;
    private final ReviewData data;

    ReviewDetails(JdbcTemplate jdbc, ReviewData data) {
        this.jdbc = jdbc;
        this.data = data;
    }

    QueuePage queue(String status, Integer page, Integer size) {
        PaymentStatus filter = null;
        if (status != null && !status.isBlank()) {
            try {
                filter = PaymentStatus.valueOf(status.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw ReviewException.badRequest("unknown status '" + status + "', use one of "
                        + java.util.Arrays.toString(PaymentStatus.values()));
            }
        }
        int pageNo = page == null ? 0 : Math.max(page, 0);
        int pageSize = size == null ? DEFAULT_SIZE : Math.min(Math.max(size, 1), MAX_SIZE);
        String where = filter == null ? "" : " WHERE p.status = ?";
        Object[] countArgs = filter == null ? new Object[0] : new Object[] {filter.name()};
        long total = jdbc.queryForObject("SELECT count(*) FROM payment p" + where, Long.class, countArgs);
        List<Object> args = new ArrayList<>(List.of(countArgs));
        args.add(pageSize);
        args.add((long) pageNo * pageSize);
        List<QueueRow> rows = jdbc.query("SELECT p.id, p.payer, p.amount, p.currency, p.date, p.status, p.needs_manual_entry, "
                        + LOW_COUNT + ", pr.match_case, pr.confidence FROM payment p"
                        + " LEFT JOIN proposal_payment pp ON pp.payment_id = p.id LEFT JOIN proposal pr ON pr.id = pp.proposal_id"
                        + where + " ORDER BY p.date, p.id LIMIT ? OFFSET ?",
                (rs, n) -> new QueueRow(rs.getLong(1), rs.getString(2), rs.getBigDecimal(3), rs.getString(4),
                        rs.getObject(5, java.time.LocalDate.class), rs.getString(6), rs.getBoolean(7), rs.getInt(8),
                        rs.getString(9), rs.getBigDecimal(10)), args.toArray());
        return new QueuePage(rows, pageNo, pageSize, total, (int) ((total + pageSize - 1) / pageSize));
    }

    PaymentDetail detail(long id) {
        ReviewData.PaymentRow p = data.read(id);
        List<String> low = ReviewData.stringList(p.ocrConfidence(), "low");
        List<String> manual = ReviewData.stringList(p.ocrConfidence(), "manual");
        ProposalView proposal = proposal(p);
        String direction = p.needsManualEntry() ? "UNKNOWN" : p.proposable() ? "CREDIT" : "DEBIT";
        String image = PaymentSource.CHECK_OCR.name().equals(p.source()) ? "/api/review/payments/" + id + "/image" : null;
        return new PaymentDetail(p.id(), p.version(), p.source(), p.status(), direction, p.amount(), p.currency(), p.date(),
                p.payer(), p.chequeNo(), p.utr(), p.reference(), p.narration(), p.proposable(), p.needsManualEntry(),
                p.returnEntry(), p.sourcePage(), image, low, manual, ReviewData.confidenceMap(p.ocrConfidence()), proposal,
                warnings(p, low, proposal), p.approvedBy(), p.approvedAt(), p.unmatchedByDecision(), p.unmatchedReason(),
                p.micr());
    }

    private ProposalView proposal(ReviewData.PaymentRow p) {
        Long proposalId = data.proposalOf(p.id());
        if (proposalId == null) return null;
        Map<String, Object> pr = jdbc.queryForMap("SELECT match_case, difference, confidence, warning, contested, edited,"
                + " confirmed_at IS NOT NULL AS confirmed, evidence FROM proposal WHERE id = ?", proposalId);
        List<Long> paymentIds = jdbc.queryForList("SELECT payment_id FROM proposal_payment WHERE proposal_id = ? ORDER BY payment_id", Long.class, proposalId);
        List<AllocationView> allocations = jdbc.query("SELECT a.payment_id, a.invoice_id, i.number, c.id, c.name, i.currency, i.amount,"
                        + " i.remaining, a.amount, a.status FROM allocation a JOIN invoice i ON i.id = a.invoice_id"
                        + " JOIN customer c ON c.id = i.customer_id WHERE a.proposal_id = ? ORDER BY a.payment_id, a.invoice_id",
                (rs, n) -> new AllocationView(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getLong(4), rs.getString(5),
                        rs.getString(6), rs.getBigDecimal(7), rs.getBigDecimal(8), rs.getBigDecimal(9), rs.getString(10)), proposalId);
        BigDecimal allocated = allocations.stream().filter(a -> a.paymentId() == p.id()).map(AllocationView::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        List<String> evidence = new ArrayList<>();
        for (String line : String.valueOf(pr.get("evidence")).split("\n")) if (!line.isBlank()) evidence.add(line);
        return new ProposalView(proposalId, (String) pr.get("match_case"), (BigDecimal) pr.get("difference"),
                (BigDecimal) pr.get("confidence"), (Boolean) pr.get("warning"), (Boolean) pr.get("contested"),
                (Boolean) pr.get("edited"), (Boolean) pr.get("confirmed"), evidence, paymentIds, allocations, allocated);
    }

    private static List<String> warnings(ReviewData.PaymentRow p, List<String> low, ProposalView pr) {
        List<String> w = new ArrayList<>();
        if (p.needsManualEntry()) {
            w.add("the amount or date could not be read from the check, type them in and set the direction to CREDIT");
        }
        if (!low.isEmpty()) w.add("low confidence fields, compare them with the image: " + String.join(", ", low));
        if (pr != null && "PROPOSED".equals(p.status())) {
            BigDecimal unallocated = p.amount().subtract(pr.allocatedTotal());
            if (unallocated.signum() > 0) w.add("overpayment: " + unallocated.toPlainString() + " of this payment is not allocated");
            Map<Long, BigDecimal> perInvoice = new LinkedHashMap<>();
            for (AllocationView a : pr.allocations()) perInvoice.merge(a.invoiceId(), a.amount(), BigDecimal::add);
            for (AllocationView a : pr.allocations()) {
                BigDecimal left = a.invoiceRemaining().subtract(perInvoice.getOrDefault(a.invoiceId(), BigDecimal.ZERO));
                if (perInvoice.remove(a.invoiceId()) != null && left.signum() > 0) {
                    w.add("underpayment: invoice " + a.invoiceNumber() + " would stay open by " + left.toPlainString());
                }
            }
            if (pr.warning()) w.add("the split does not add up to the payment amount");
            if (pr.contested()) w.add("another proposal competes for the same invoice, the first approval wins");
        }
        if (pr != null && pr.paymentIds().size() > 1) {
            w.add("this proposal covers " + pr.paymentIds().size() + " payments, they are approved and reopened together");
        }
        return w;
    }
}
