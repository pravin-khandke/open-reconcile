package com.openreconcile.matching;

import static com.openreconcile.matching.TestInvoices.invoice;
import static com.openreconcile.matching.TestInvoices.payment;
import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.domain.Invoice;
import com.openreconcile.domain.Payment;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class MatchProposalTest {
    private static final long TOL0 = 0;
    private static final double HIGH = 0.90;

    private static ScoredInvoice scored(Invoice i, double score, MatchReason... reasons) {
        return new ScoredInvoice(i, score, List.of(reasons));
    }

    private static MatchProposal build(Payment p, List<ScoredInvoice> chosen, long tol) {
        List<Invoice> invoices = chosen.stream().map(ScoredInvoice::invoice).toList();
        MatchResult r = new MatchClassifier(() -> BigDecimal.ZERO).classify(p, invoices, tol);
        return MatchProposal.forPayment(p, chosen, r, tol);
    }

    private static BigDecimal allocated(MatchProposal m) {
        return m.allocations().stream().map(MatchProposal.ProposedAllocation::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    @Test
    void exact_allocates_the_invoice_remaining() {
        Payment p = payment("1180.00");
        Invoice i = invoice("1180.00");
        MatchProposal m = build(p, List.of(scored(i, 0.95, MatchReason.UTR)), TOL0);
        assertThat(m.matchCase()).isEqualTo(MatchCase.EXACT);
        assertThat(m.paymentIds()).containsExactly(p.getId());
        assertThat(m.paymentId()).isEqualTo(p.getId());
        assertThat(m.allocations()).hasSize(1);
        assertThat(m.allocations().get(0).invoiceId()).isEqualTo(i.getId());
        assertThat(m.allocations().get(0).amount()).isEqualByComparingTo("1180.00");
        assertThat(m.difference()).isEqualByComparingTo("0");
        assertThat(m.warning()).isFalse();
        assertThat(m.evidence()).anyMatch(e -> e.contains("UTR"));
    }

    @Test
    void overpayment_allocates_the_remaining_and_leaves_the_excess_unallocated() {
        Payment p = payment("1250.00");
        MatchProposal m = build(p, List.of(scored(invoice("1180.00"), 0.95, MatchReason.UTR)), TOL0);
        assertThat(m.matchCase()).isEqualTo(MatchCase.OVERPAYMENT);
        assertThat(allocated(m)).isEqualByComparingTo("1180.00");
        assertThat(m.difference()).isEqualByComparingTo("70.00");
        assertThat(allocated(m).add(m.difference())).isEqualByComparingTo(p.getAmount());
    }

    @Test
    void underpayment_allocates_the_payment_amount_and_never_more() {
        Payment p = payment("1000.00");
        MatchProposal m = build(p, List.of(scored(invoice("1180.00"), 0.95, MatchReason.UTR)), TOL0);
        assertThat(m.matchCase()).isEqualTo(MatchCase.UNDERPAYMENT);
        assertThat(allocated(m)).isEqualByComparingTo("1000.00");
        assertThat(m.difference()).isEqualByComparingTo("-180.00");
    }

    @Test
    void balanced_split_gives_each_invoice_its_remaining() {
        Payment p = payment("600.00");
        MatchProposal m = build(p, List.of(scored(invoice("100.00"), 0.7), scored(invoice("200.50"), 0.6),
                scored(invoice("299.50"), 0.5)), TOL0);
        assertThat(m.matchCase()).isEqualTo(MatchCase.SPLIT);
        assertThat(m.allocations()).extracting(a -> a.amount().toPlainString())
                .containsExactly("100.0000", "200.5000", "299.5000");
        assertThat(m.warning()).isFalse();
    }

    @Test
    void over_split_is_capped_by_the_payment_and_flagged() {
        Payment p = payment("500.00");
        MatchProposal m = build(p, List.of(scored(invoice("300.00"), 0.7), scored(invoice("300.00"), 0.6)), TOL0);
        assertThat(m.matchCase()).isEqualTo(MatchCase.SPLIT);
        assertThat(m.allocations()).extracting(a -> a.amount().toPlainString()).containsExactly("300.0000", "200.0000");
        assertThat(allocated(m)).isEqualByComparingTo(p.getAmount());
        assertThat(m.difference()).isEqualByComparingTo("-100.00");
        assertThat(m.warning()).isTrue();
    }

    @Test
    void partial_split_with_excess_money_leaves_the_excess_unallocated_and_is_flagged() {
        Payment p = payment("700.00");
        MatchProposal m = build(p, List.of(scored(invoice("300.00"), 0.7), scored(invoice("300.00"), 0.6)), TOL0);
        assertThat(allocated(m)).isEqualByComparingTo("600.00");
        assertThat(m.difference()).isEqualByComparingTo("100.00");
        assertThat(m.warning()).isTrue();
    }

    @Test
    void allocations_never_exceed_the_payment_for_any_case() {
        for (String amount : List.of("0.0001", "99.9999", "100.00", "100.0001", "250.00", "999.99")) {
            Payment p = payment(amount);
            for (List<ScoredInvoice> chosen : List.of(
                    List.of(scored(invoice("100.00"), 0.9)),
                    List.of(scored(invoice("100.00"), 0.9), scored(invoice("50.00"), 0.8)))) {
                MatchProposal m = build(p, chosen, TOL0);
                assertThat(allocated(m)).isLessThanOrEqualTo(p.getAmount());
            }
        }
    }

    @Test
    void a_fuzzy_only_proposal_never_reaches_high_confidence_in_any_case() {
        double fuzzyMax = Scorer.FUZZY_CAP;
        for (String amount : List.of("100.00", "150.00", "60.00")) {
            MatchProposal single = build(payment(amount), List.of(scored(invoice("100.00"), fuzzyMax, MatchReason.TRIGRAM_NAME)), TOL0);
            assertThat(single.confidence()).isLessThan(HIGH);
        }
        MatchProposal split = build(payment("300.00"), List.of(scored(invoice("100.00"), fuzzyMax),
                scored(invoice("100.00"), fuzzyMax), scored(invoice("100.00"), fuzzyMax)), TOL0);
        assertThat(split.confidence()).isLessThan(HIGH);
        MatchProposal exactFuzzy = build(payment("100.00"), List.of(scored(invoice("100.00"), fuzzyMax)), TOL0);
        assertThat(exactFuzzy.confidence()).isLessThanOrEqualTo(fuzzyMax);
    }

    @Test
    void confidence_is_the_weakest_score_degraded_by_the_case_and_stays_in_range() {
        MatchProposal exact = build(payment("100.00"), List.of(scored(invoice("100.00"), 0.95)), TOL0);
        assertThat(exact.confidence()).isEqualTo(0.95);
        MatchProposal over = build(payment("150.00"), List.of(scored(invoice("100.00"), 0.95)), TOL0);
        assertThat(over.confidence()).isEqualTo(0.95 * MatchProposal.NON_EXACT_FACTOR);
        MatchProposal split = build(payment("200.00"), List.of(scored(invoice("100.00"), 0.9),
                scored(invoice("100.00"), 0.8)), TOL0);
        assertThat(split.confidence()).isEqualTo(0.8 * MatchProposal.SPLIT_FACTOR);
        MatchProposal flagged = build(payment("250.00"), List.of(scored(invoice("100.00"), 0.9),
                scored(invoice("100.00"), 0.8)), TOL0);
        assertThat(flagged.confidence()).isEqualTo(0.8 * MatchProposal.WARNING_FACTOR);
        assertThat(exact.confidence()).isBetween(0.0, 1.0);
    }

    @Test
    void multi_payment_proposal_links_each_payment_to_the_invoice_for_its_own_amount() {
        Payment a = payment("400.00");
        Payment b = payment("600.00");
        Invoice i = invoice("1000.00");
        MatchProposal m = MatchProposal.forMultiPayment(List.of(a, b), scored(i, 0.7, MatchReason.TRIGRAM_NAME),
                List.of(0.7, 0.65), BigDecimal.ZERO.setScale(4));
        assertThat(m.matchCase()).isEqualTo(MatchCase.MULTI_PAYMENT);
        assertThat(m.paymentIds()).containsExactly(a.getId(), b.getId());
        assertThat(m.allocations()).extracting(MatchProposal.ProposedAllocation::paymentId).containsExactly(a.getId(), b.getId());
        assertThat(m.allocations()).extracting(x -> x.amount().toPlainString()).containsExactly("400.0000", "600.0000");
        assertThat(m.confidence()).isEqualTo(0.65 * MatchProposal.MULTI_FACTOR);
        assertThat(m.confidence()).isLessThan(HIGH);
    }

    @Test
    void a_partner_that_gets_no_allocation_is_left_out_of_the_multi_payment_proposal() {
        Payment a = payment("1000.00");
        Payment b = payment("0.50");   // only inside the tolerance: the invoice is already covered
        Invoice i = invoice("1000.00");
        MatchProposal m = MatchProposal.forMultiPayment(List.of(a, b), scored(i, 0.7), List.of(0.7, 0.6),
                new BigDecimal("0.5000"));
        assertThat(m.paymentIds()).containsExactly(a.getId());
        assertThat(m.allocations()).extracting(MatchProposal.ProposedAllocation::paymentId).containsExactly(a.getId());
        assertThat(m.allocations()).hasSize(1);
    }

    @Test
    void with_evidence_adds_one_line_and_keeps_everything_else() {
        MatchProposal m = build(payment("100.00"), List.of(scored(invoice("100.00"), 0.9)), TOL0);
        MatchProposal n = m.withEvidence("search hit the time limit");
        assertThat(n.evidence()).endsWith("search hit the time limit");
        assertThat(n.evidence()).hasSize(m.evidence().size() + 1);
        assertThat(n.allocations()).isEqualTo(m.allocations());
        assertThat(n.confidence()).isEqualTo(m.confidence());
    }
}
