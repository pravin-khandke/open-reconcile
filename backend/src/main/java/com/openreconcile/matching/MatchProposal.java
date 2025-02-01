package com.openreconcile.matching;

import com.openreconcile.domain.Invoice;
import com.openreconcile.domain.Payment;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * What the system suggests for one payment (or, for MULTI_PAYMENT, one invoice and several payments). Nothing
 * here is confirmed: a person approves it later.
 *
 * <p><b>Allocations never invent money.</b> Each payment is allocated in order, every invoice up to its
 * remaining and the payment up to what it still has. So the sum of the allocations of a payment is the lower
 * of the payment amount and the total remaining of its invoices:
 * <ul>
 *   <li>EXACT and balanced SPLIT: every invoice gets its remaining.</li>
 *   <li>OVERPAYMENT: the invoice gets its remaining. The excess is the {@code difference} and stays
 *       unallocated (it is not applied to anything).</li>
 *   <li>UNDERPAYMENT: the invoice gets the payment amount and stays partly open.</li>
 *   <li>SPLIT with a non-zero difference (partial split or over-split): invoices are filled in the given
 *       order until the payment is used up, {@code difference} carries the gap and {@code warning} is true.</li>
 *   <li>MULTI_PAYMENT: every payment is allocated its own amount to the one invoice.</li>
 * </ul>
 *
 * <p><b>Confidence</b> is in 0..1. It starts from the weakest candidate score of the invoices (or, for
 * MULTI_PAYMENT, of the payments) and is only ever multiplied by a factor of at most 1, never boosted:
 * EXACT 1.0, balanced SPLIT {@value #SPLIT_FACTOR}, MULTI_PAYMENT {@value #MULTI_FACTOR}, OVERPAYMENT and
 * UNDERPAYMENT {@value #NON_EXACT_FACTOR}, SPLIT with a warning {@value #WARNING_FACTOR}. The scorer caps a
 * fuzzy-only candidate at 0.70, so a fuzzy-only proposal is always below CONFIDENCE_HIGH.
 *
 * @param difference payments minus invoices remaining, scale 4. Positive is an excess, negative a shortfall.
 * @param warning    true for a SPLIT that does not add up (partial or over-split)
 */
public record MatchProposal(List<Long> paymentIds, List<ProposedAllocation> allocations, MatchCase matchCase,
                            BigDecimal difference, double confidence, List<String> evidence, boolean warning) {
    static final double SPLIT_FACTOR = 0.95;
    static final double MULTI_FACTOR = 0.90;
    static final double NON_EXACT_FACTOR = 0.85;
    static final double WARNING_FACTOR = 0.70;

    public record ProposedAllocation(long paymentId, long invoiceId, BigDecimal amount) {}

    public MatchProposal {
        paymentIds = List.copyOf(paymentIds);
        allocations = List.copyOf(allocations);
        evidence = List.copyOf(evidence);
    }

    /** The same proposal with one more evidence line. */
    public MatchProposal withEvidence(String line) {
        List<String> more = new ArrayList<>(evidence);
        more.add(line);
        return new MatchProposal(paymentIds, allocations, matchCase, difference, confidence, more, warning);
    }

    /** The payment of a one payment proposal. */
    public long paymentId() {
        return paymentIds.get(0);
    }

    /** One payment against one or more invoices, given in the order they should be filled. */
    static MatchProposal forPayment(Payment payment, List<ScoredInvoice> chosen, MatchResult result, long toleranceUnits) {
        long left = MinorUnits.toUnits(payment.getAmount());
        List<ProposedAllocation> allocations = new ArrayList<>();
        List<String> evidence = new ArrayList<>();
        double weakest = 1.0;
        for (ScoredInvoice s : chosen) {
            Invoice inv = s.invoice();
            long remaining = MinorUnits.toUnits(inv.getRemaining());
            long give = Math.min(remaining, left);
            if (give > 0) {
                allocations.add(new ProposedAllocation(payment.getId(), inv.getId(), MinorUnits.fromUnits(give)));
                left -= give;
            }
            weakest = Math.min(weakest, s.score());
            evidence.add("invoice " + inv.getNumber() + " (id " + inv.getId() + ") remaining "
                    + inv.getRemaining().toPlainString() + ", score " + score(s.score()) + reasons(s));
        }
        MatchCase c = result.matchCase();
        boolean warning = c == MatchCase.SPLIT && Math.abs(MinorUnits.toUnits(result.difference())) > toleranceUnits;
        double factor = switch (c) {
            case EXACT -> 1.0;
            case SPLIT -> warning ? WARNING_FACTOR : SPLIT_FACTOR;
            case OVERPAYMENT, UNDERPAYMENT -> NON_EXACT_FACTOR;
            case MULTI_PAYMENT -> MULTI_FACTOR;
            case UNMATCHED -> 0.0;
        };
        evidence.add("payment " + payment.getAmount().toPlainString() + " " + payment.getCurrency()
                + ", case " + c + ", difference " + result.difference().toPlainString());
        if (c == MatchCase.OVERPAYMENT || (c == MatchCase.SPLIT && result.difference().signum() > 0)) {
            evidence.add("excess " + result.difference().toPlainString() + " is not applied to any invoice");
        }
        if (warning) evidence.add("warning: the invoices do not add up to the payment");
        return new MatchProposal(List.of(payment.getId()), allocations, c, result.difference(),
                clamp(weakest * factor), evidence, warning);
    }

    /**
     * Several payments against one invoice. {@code scores} holds the score of the invoice for each payment, in
     * the same order. {@code difference} is the sum of the payments minus the invoice remaining.
     */
    static MatchProposal forMultiPayment(List<Payment> payments, ScoredInvoice invoice, List<Double> scores,
                                         BigDecimal difference) {
        Invoice inv = invoice.invoice();
        long left = MinorUnits.toUnits(inv.getRemaining());
        List<ProposedAllocation> allocations = new ArrayList<>();
        List<Long> ids = new ArrayList<>();
        for (Payment p : payments) {
            long give = Math.min(MinorUnits.toUnits(p.getAmount()), left);
            // A payment that would get no allocation is left out, so none is PROPOSED without one.
            if (give > 0) {
                ids.add(p.getId());
                allocations.add(new ProposedAllocation(p.getId(), inv.getId(), MinorUnits.fromUnits(give)));
                left -= give;
            }
        }
        double weakest = scores.stream().mapToDouble(Double::doubleValue).min().orElse(0.0);
        List<String> evidence = new ArrayList<>();
        evidence.add("invoice " + inv.getNumber() + " (id " + inv.getId() + ") remaining "
                + inv.getRemaining().toPlainString() + reasons(invoice));
        evidence.add(payments.size() + " payments add up to the invoice: "
                + payments.stream().map(p -> p.getId() + "=" + p.getAmount().toPlainString()).collect(Collectors.joining(", "))
                + ", difference " + difference.toPlainString());
        return new MatchProposal(ids, allocations, MatchCase.MULTI_PAYMENT, difference,
                clamp(weakest * MULTI_FACTOR), evidence, false);
    }

    private static double clamp(double v) {
        return Math.max(0.0, Math.min(1.0, v));
    }

    private static String score(double s) {
        return String.format(Locale.ROOT, "%.2f", s);
    }

    private static String reasons(ScoredInvoice s) {
        return s.reasons().isEmpty() ? "" : " via " + s.reasons().stream().map(Enum::name).collect(Collectors.joining(", "));
    }
}
