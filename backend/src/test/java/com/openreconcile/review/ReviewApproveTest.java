package com.openreconcile.review;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openreconcile.matching.MatchCase;
import com.openreconcile.matching.MatchProposal.ProposedAllocation;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class ReviewApproveTest extends ReviewTestBase {
    private final ObjectMapper json = new ObjectMapper();

    private long[] exactPair() {
        long c = customer("Acme Traders");
        long inv = invoice(c, "INV-1", "100.00", "INR");
        long p = payment("100.00", "INR", "Acme Traders");
        propose(p, inv, "100.00", MatchCase.EXACT, "0");
        return new long[] {p, inv};
    }

    @Test
    void approve_reduces_invoice_remaining() {
        long[] ids = exactPair();
        PaymentDetail d = review.approve(ids[0], new ReviewModels.ApproveRequest(version(ids[0]), null, null, null), "rev");

        assertThat(d.status()).isEqualTo("APPROVED");
        assertThat(d.approvedBy()).isEqualTo("rev");
        assertThat(remaining(ids[1])).isEqualByComparingTo("0.00");
        assertThat(jdbc.queryForList("SELECT status FROM allocation WHERE payment_id = ?", String.class, ids[0]))
                .containsExactly("CONFIRMED");
        assertThat(count("SELECT count(*) FROM proposal WHERE confirmed_at IS NOT NULL")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM audit_log WHERE action = 'REVIEW_APPROVE' AND user_name = 'rev' AND entity_id = ?",
                String.valueOf(ids[0]))).isEqualTo(1);
    }

    @Test
    void approve_with_unconfirmed_difference_is_refused() {
        long c = customer("Acme Traders");
        long inv = invoice(c, "INV-1", "100.00", "INR");
        long p = payment("120.00", "INR", "Acme Traders");
        propose(p, inv, "100.00", MatchCase.OVERPAYMENT, "20.00");

        ReviewException e = refused(() -> review.approve(p, new ReviewModels.ApproveRequest(version(p), null, null, null), "rev"));
        assertThat(e.status()).isEqualTo(409);
        assertThat(e.getMessage()).contains("20.00").contains("overpayment");
        assertThat(statusOf(p)).isEqualTo("PROPOSED");
        assertThat(remaining(inv)).isEqualByComparingTo("100.00");

        // an underpayment confirmation does not cover an overpayment
        refused(() -> review.approve(p, new ReviewModels.ApproveRequest(version(p), null, true, null), "rev"));
        assertThat(statusOf(p)).isEqualTo("PROPOSED");

        review.approve(p, new ReviewModels.ApproveRequest(version(p), true, null, null), "rev");
        assertThat(statusOf(p)).isEqualTo("APPROVED");
        assertThat(remaining(inv)).isEqualByComparingTo("0.00");
    }

    @Test
    void an_underpayment_needs_its_own_confirmation_and_leaves_the_invoice_open() {
        long c = customer("Acme Traders");
        long inv = invoice(c, "INV-1", "100.00", "INR");
        long p = payment("60.00", "INR", "Acme Traders");
        propose(p, inv, "60.00", MatchCase.UNDERPAYMENT, "-40.00");

        ReviewException e = refused(() -> review.approve(p, new ReviewModels.ApproveRequest(version(p), null, null, null), "rev"));
        assertThat(e.status()).isEqualTo(409);
        assertThat(e.getMessage()).contains("40.00").contains("underpayment");
        refused(() -> review.approve(p, new ReviewModels.ApproveRequest(version(p), true, null, null), "rev"));

        review.approve(p, new ReviewModels.ApproveRequest(version(p), null, true, null), "rev");
        assertThat(remaining(inv)).isEqualByComparingTo("40.00");
    }

    @Test
    void an_exact_match_needs_no_confirmation_and_a_difference_inside_the_tolerance_is_exact() {
        settings.apply(java.util.Map.of("AMOUNT_TOLERANCE", "0.05"), "test");
        long c = customer("Acme Traders");
        long inv = invoice(c, "INV-1", "100.00", "INR");
        long p = payment("99.97", "INR", "Acme Traders");
        propose(p, inv, "99.97", MatchCase.EXACT, "-0.03");
        review.approve(p, new ReviewModels.ApproveRequest(version(p), null, null, null), "rev");
        assertThat(statusOf(p)).isEqualTo("APPROVED");
        assertThat(remaining(inv)).isEqualByComparingTo("0.03");
    }

    @Test
    void a_payment_that_needs_manual_entry_is_never_approved() {
        long[] ids = exactPair();
        jdbc.update("UPDATE payment SET needs_manual_entry = true WHERE id = ?", ids[0]);
        ReviewException e = refused(() -> review.approve(ids[0], new ReviewModels.ApproveRequest(version(ids[0]), null, null, null), "rev"));
        assertThat(e.status()).isEqualTo(409);
        assertThat(e.getMessage()).contains("manual");
        assertThat(statusOf(ids[0])).isEqualTo("PROPOSED");
        assertThat(remaining(ids[1])).isEqualByComparingTo("100.00");
    }

    @Test
    void low_confidence_fields_must_be_acknowledged() {
        long[] ids = exactPair();
        jdbc.update("UPDATE payment SET ocr_confidence = '{\"confidence\":{\"amount\":0.4},\"low\":[\"amount\",\"payer\"]}'::jsonb WHERE id = ?", ids[0]);
        ReviewException e = refused(() -> review.approve(ids[0], new ReviewModels.ApproveRequest(version(ids[0]), null, null, null), "rev"));
        assertThat(e.status()).isEqualTo(409);
        assertThat(e.getMessage()).contains("amount").contains("payer");
        assertThat(statusOf(ids[0])).isEqualTo("PROPOSED");

        review.approve(ids[0], new ReviewModels.ApproveRequest(version(ids[0]), null, null, true), "rev");
        assertThat(statusOf(ids[0])).isEqualTo("APPROVED");
    }

    @Test
    void a_payment_without_allocations_or_without_a_proposal_is_never_approved() {
        long p = payment("100.00", "INR", "Acme Traders");
        assertThat(refused(() -> review.approve(p, new ReviewModels.ApproveRequest(version(p), null, null, null), "rev")).status()).isEqualTo(409);
        long c = customer("Acme");
        long inv = invoice(c, "INV-1", "100.00", "INR");
        long q = payment("100.00", "INR", "Acme");
        propose(q, inv, "100.00", MatchCase.EXACT, "0");
        jdbc.update("DELETE FROM allocation WHERE payment_id = ?", q);
        assertThat(refused(() -> review.approve(q, new ReviewModels.ApproveRequest(version(q), null, null, null), "rev")).status()).isEqualTo(409);
        assertThat(statusOf(q)).isEqualTo("PROPOSED");
    }

    @Test
    void the_second_approval_of_an_over_contested_invoice_fails() {
        long c = customer("Acme Traders");
        long inv = invoice(c, "INV-1", "100.00", "INR");
        long p1 = payment("100.00", "INR", "Acme Traders");
        long p2 = payment("100.00", "INR", "Acme Traders");
        propose(p1, inv, "100.00", MatchCase.EXACT, "0");
        propose(p2, inv, "100.00", MatchCase.EXACT, "0");
        assertThat(count("SELECT count(*) FROM proposal WHERE contested")).isEqualTo(2);

        review.approve(p1, new ReviewModels.ApproveRequest(version(p1), null, null, null), "rev");
        ReviewException e = refused(() -> review.approve(p2, new ReviewModels.ApproveRequest(version(p2), null, null, null), "rev"));
        assertThat(e.status()).isEqualTo(409);
        assertThat(e.getMessage()).contains("INV-1");
        assertThat(statusOf(p2)).isEqualTo("PROPOSED");
        assertThat(remaining(inv)).isEqualByComparingTo("0.00");
        assertThat(count("SELECT count(*) FROM proposal WHERE contested")).isZero();
    }

    @Test
    void concurrent_approvals_never_drive_the_remaining_negative() throws Exception {
        long c = customer("Acme Traders");
        long inv = invoice(c, "INV-1", "100.00", "INR");
        long p1 = payment("100.00", "INR", "Acme Traders");
        long p2 = payment("100.00", "INR", "Acme Traders");
        propose(p1, inv, "100.00", MatchCase.EXACT, "0");
        propose(p2, inv, "100.00", MatchCase.EXACT, "0");

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<String>> results = new ArrayList<>();
        for (long id : new long[] {p1, p2}) {
            results.add(pool.submit(() -> {
                go.await();
                try {
                    review.approve(id, new ReviewModels.ApproveRequest(version(id), null, null, null), "rev");
                    return "ok";
                } catch (ReviewException e) {
                    return "refused " + e.status();
                }
            }));
        }
        go.countDown();
        List<String> outcome = new ArrayList<>();
        for (Future<String> f : results) outcome.add(f.get(60, TimeUnit.SECONDS));
        pool.shutdownNow();

        assertThat(outcome).containsExactlyInAnyOrder("ok", "refused 409");
        assertThat(remaining(inv)).isGreaterThanOrEqualTo(BigDecimal.ZERO).isEqualByComparingTo("0.00");
        assertThat(count("SELECT count(*) FROM payment WHERE status = 'APPROVED'")).isEqualTo(1);
    }

    @Test
    void a_multi_payment_proposal_is_approved_for_all_its_payments_together() {
        long c = customer("Acme Traders");
        long inv = invoice(c, "INV-1", "100.00", "INR");
        long p1 = payment("60.00", "INR", "Acme Traders");
        long p2 = payment("40.00", "INR", "Acme Traders");
        proposeSplit(MatchCase.MULTI_PAYMENT, "0", List.of(p1, p2), List.of(
                new ProposedAllocation(p1, inv, new BigDecimal("60.00")), new ProposedAllocation(p2, inv, new BigDecimal("40.00"))));

        review.approve(p2, new ReviewModels.ApproveRequest(version(p2), null, null, null), "rev");
        assertThat(statusOf(p1)).isEqualTo("APPROVED");
        assertThat(statusOf(p2)).isEqualTo("APPROVED");
        assertThat(remaining(inv)).isEqualByComparingTo("0.00");
        assertThat(count("SELECT count(*) FROM audit_log WHERE action = 'REVIEW_APPROVE'")).isEqualTo(2);

        review.reopen(p1, version(p1), "rev");
        assertThat(statusOf(p1)).isEqualTo("PROPOSED");
        assertThat(statusOf(p2)).isEqualTo("PROPOSED");
        assertThat(remaining(inv)).isEqualByComparingTo("100.00");
    }

    @Test
    void a_multi_payment_approval_is_all_or_nothing() {
        long c = customer("Acme Traders");
        long inv = invoice(c, "INV-1", "100.00", "INR");
        long p1 = payment("60.00", "INR", "Acme Traders");
        long p2 = payment("40.00", "INR", "Acme Traders");
        proposeSplit(MatchCase.MULTI_PAYMENT, "0", List.of(p1, p2), List.of(
                new ProposedAllocation(p1, inv, new BigDecimal("60.00")), new ProposedAllocation(p2, inv, new BigDecimal("40.00"))));
        jdbc.update("UPDATE payment SET ocr_confidence = '{\"low\":[\"payer\"]}'::jsonb WHERE id = ?", p2);

        refused(() -> review.approve(p1, new ReviewModels.ApproveRequest(version(p1), null, null, null), "rev"));
        assertThat(statusOf(p1)).isEqualTo("PROPOSED");
        assertThat(statusOf(p2)).isEqualTo("PROPOSED");
        assertThat(remaining(inv)).isEqualByComparingTo("100.00");
        assertThat(count("SELECT count(*) FROM allocation WHERE status = 'CONFIRMED'")).isZero();
    }

    @Test
    void approval_audit_rows_carry_the_old_and_new_invoice_remaining() throws Exception {
        long[] ids = exactPair();
        review.approve(ids[0], new ReviewModels.ApproveRequest(version(ids[0]), null, null, null), "rev");
        String detail = jdbc.queryForObject("SELECT detail FROM audit_log WHERE action = 'REVIEW_APPROVE'", String.class);
        JsonNode n = json.readTree(detail);
        assertThat(n.at("/invoices/0/invoiceId").asLong()).isEqualTo(ids[1]);
        assertThat(n.at("/invoices/0/remaining/old").asText()).isEqualTo("100.0000");
        assertThat(n.at("/invoices/0/remaining/new").asText()).isEqualTo("0.0000");
        assertThat(n.at("/status/old").asText()).isEqualTo("PROPOSED");
        assertThat(n.at("/status/new").asText()).isEqualTo("APPROVED");
    }
}
