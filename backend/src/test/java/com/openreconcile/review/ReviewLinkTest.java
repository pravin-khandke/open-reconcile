package com.openreconcile.review;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openreconcile.matching.MatchCase;
import com.openreconcile.matching.MatchProposal.ProposedAllocation;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class ReviewLinkTest extends ReviewTestBase {
    private final ObjectMapper json = new ObjectMapper();

    private ReviewModels.LinkRequest link(long paymentId, long invoice, String amount) {
        return new ReviewModels.LinkRequest(version(paymentId), invoice, new BigDecimal(amount));
    }

    @Test
    void a_link_on_a_new_payment_creates_an_edited_proposal() {
        long c = customer("Acme");
        long inv = invoice(c, "INV-1", "100.00", "INR");
        long p = payment("100.00", "INR", "Acme");
        PaymentDetail d = review.link(p, link(p, inv, "100.00"), "rev");

        assertThat(d.status()).isEqualTo("PROPOSED");
        assertThat(d.proposal().edited()).isTrue();
        assertThat(d.proposal().matchCase()).isEqualTo("EXACT");
        assertThat(d.proposal().allocations()).hasSize(1);
        assertThat(d.proposal().allocations().get(0).invoiceNumber()).isEqualTo("INV-1");
        assertThat(count("SELECT count(*) FROM audit_log WHERE action = 'REVIEW_LINK' AND entity_id = ?", String.valueOf(p))).isEqualTo(1);
    }

    @Test
    void more_links_extend_the_proposal_and_recompute_the_case() {
        long c = customer("Acme");
        long inv1 = invoice(c, "INV-1", "60.00", "INR");
        long inv2 = invoice(c, "INV-2", "40.00", "INR");
        long p = payment("100.00", "INR", "Acme");
        review.link(p, link(p, inv1, "60.00"), "rev");
        PaymentDetail d = review.link(p, link(p, inv2, "40.00"), "rev");
        assertThat(d.proposal().matchCase()).isEqualTo("SPLIT");
        assertThat(d.proposal().allocations()).hasSize(2);
        assertThat(d.proposal().difference()).isEqualByComparingTo("0");

        // linking the same invoice again replaces that allocation
        d = review.link(p, link(p, inv2, "30.00"), "rev");
        assertThat(d.proposal().allocations()).hasSize(2);
        assertThat(count("SELECT count(*) FROM allocation WHERE payment_id = ?", p)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT amount FROM allocation WHERE invoice_id = ?", BigDecimal.class, inv2)).isEqualByComparingTo("30.00");
        assertThat(remaining(inv2)).isEqualByComparingTo("40.00");
    }

    @Test
    void link_validations() {
        long c = customer("Acme");
        long inv = invoice(c, "INV-1", "100.00", "INR");
        long usdInv = invoice(c, "INV-U", "100.00", "USD");
        long paid = invoice(c, "INV-P", "100.00", "INR");
        jdbc.update("UPDATE invoice SET remaining = 0 WHERE id = ?", paid);
        long p = payment("100.00", "INR", "Acme");

        assertThat(refused(() -> review.link(p, link(p, inv, "0"), "rev")).status()).isEqualTo(400);
        assertThat(refused(() -> review.link(p, link(p, inv, "-1"), "rev")).status()).isEqualTo(400);
        assertThat(refused(() -> review.link(p, link(p, inv, "1.00001"), "rev")).status()).isEqualTo(400);
        assertThat(refused(() -> review.link(p, new ReviewModels.LinkRequest(version(p), null, BigDecimal.ONE), "rev")).status()).isEqualTo(400);
        assertThat(refused(() -> review.link(p, link(p, 999999L, "1.00"), "rev")).status()).isEqualTo(404);
        ReviewException cur = refused(() -> review.link(p, link(p, usdInv, "50.00"), "rev"));
        assertThat(cur.status()).isEqualTo(409);
        assertThat(cur.getMessage()).contains("currency");
        assertThat(refused(() -> review.link(p, link(p, paid, "10.00"), "rev")).status()).isEqualTo(409);
        ReviewException over = refused(() -> review.link(p, link(p, inv, "100.01"), "rev"));
        assertThat(over.status()).isEqualTo(409);
        assertThat(over.getMessage()).contains("remaining");
        assertThat(statusOf(p)).isEqualTo("NEW");
        assertThat(count("SELECT count(*) FROM proposal")).isZero();
    }

    @Test
    void the_allocations_of_a_payment_never_exceed_its_amount() {
        long c = customer("Acme");
        long inv1 = invoice(c, "INV-1", "80.00", "INR");
        long inv2 = invoice(c, "INV-2", "80.00", "INR");
        long p = payment("100.00", "INR", "Acme");
        review.link(p, link(p, inv1, "60.00"), "rev");
        ReviewException e = refused(() -> review.link(p, link(p, inv2, "50.00"), "rev"));
        assertThat(e.status()).isEqualTo(409);
        assertThat(e.getMessage()).contains("payment");
        assertThat(count("SELECT count(*) FROM allocation WHERE payment_id = ?", p)).isEqualTo(1);
        // replacing the same invoice is measured without its old amount
        review.link(p, link(p, inv1, "80.00"), "rev");
    }

    @Test
    void links_are_refused_for_payments_that_are_decided_or_not_proposable() {
        long c = customer("Acme");
        long inv = invoice(c, "INV-1", "100.00", "INR");
        long p = payment("100.00", "INR", "Acme");
        jdbc.update("UPDATE payment SET status = 'UNMATCHED' WHERE id = ?", p);
        assertThat(refused(() -> review.link(p, link(p, inv, "10.00"), "rev")).status()).isEqualTo(409);
        long q = payment("100.00", "INR", "Acme");
        jdbc.update("UPDATE payment SET proposable = false WHERE id = ?", q);
        assertThat(refused(() -> review.link(q, link(q, inv, "10.00"), "rev")).status()).isEqualTo(409);
    }

    @Test
    void unlink_removes_allocation_and_audits() throws Exception {
        long c = customer("Acme");
        long inv1 = invoice(c, "INV-1", "60.00", "INR");
        long inv2 = invoice(c, "INV-2", "40.00", "INR");
        long p = payment("100.00", "INR", "Acme");
        proposeSplit(MatchCase.SPLIT, "0", List.of(p), List.of(
                new ProposedAllocation(p, inv1, new BigDecimal("60.00")), new ProposedAllocation(p, inv2, new BigDecimal("40.00"))));

        PaymentDetail d = review.unlink(p, inv2, version(p), "rev");
        assertThat(d.status()).isEqualTo("PROPOSED");
        assertThat(d.proposal().allocations()).hasSize(1);
        assertThat(d.proposal().matchCase()).isEqualTo("OVERPAYMENT");
        assertThat(d.proposal().edited()).isTrue();
        assertThat(count("SELECT count(*) FROM allocation WHERE payment_id = ? AND invoice_id = ?", p, inv2)).isZero();
        String detail = jdbc.queryForObject("SELECT detail FROM audit_log WHERE action = 'REVIEW_UNLINK' AND entity_id = ? AND user_name = 'rev'",
                String.class, String.valueOf(p));
        JsonNode n = json.readTree(detail);
        assertThat(n.get("invoiceId").asLong()).isEqualTo(inv2);
        assertThat(n.get("amount").asText()).isEqualTo("40.0000");
        assertThat(n.at("/matchCase/old").asText()).isEqualTo("SPLIT");
        assertThat(n.at("/matchCase/new").asText()).isEqualTo("OVERPAYMENT");
    }

    @Test
    void unlinking_the_last_allocation_returns_the_payment_to_new() {
        long c = customer("Acme");
        long inv = invoice(c, "INV-1", "100.00", "INR");
        long p = payment("100.00", "INR", "Acme");
        propose(p, inv, "100.00", MatchCase.EXACT, "0");
        PaymentDetail d = review.unlink(p, inv, version(p), "rev");
        assertThat(d.status()).isEqualTo("NEW");
        assertThat(d.proposal()).isNull();
        assertThat(count("SELECT count(*) FROM proposal")).isZero();
        assertThat(count("SELECT count(*) FROM allocation")).isZero();
        assertThat(refused(() -> review.unlink(p, inv, version(p), "rev")).status()).isEqualTo(409);
    }

    @Test
    void unlinking_an_invoice_that_is_not_linked_is_a_404() {
        long c = customer("Acme");
        long inv = invoice(c, "INV-1", "100.00", "INR");
        long other = invoice(c, "INV-2", "100.00", "INR");
        long p = payment("100.00", "INR", "Acme");
        propose(p, inv, "100.00", MatchCase.EXACT, "0");
        assertThat(refused(() -> review.unlink(p, other, version(p), "rev")).status()).isEqualTo(404);
    }

    @Test
    void links_and_unlinks_on_a_multi_payment_proposal_are_refused() {
        long c = customer("Acme");
        long inv = invoice(c, "INV-1", "100.00", "INR");
        long other = invoice(c, "INV-2", "100.00", "INR");
        long p1 = payment("60.00", "INR", "Acme");
        long p2 = payment("40.00", "INR", "Acme");
        proposeSplit(MatchCase.MULTI_PAYMENT, "0", List.of(p1, p2), List.of(
                new ProposedAllocation(p1, inv, new BigDecimal("60.00")), new ProposedAllocation(p2, inv, new BigDecimal("40.00"))));
        ReviewException e = refused(() -> review.unlink(p1, inv, version(p1), "rev"));
        assertThat(e.status()).isEqualTo(409);
        assertThat(e.getMessage()).contains("several payments");
        assertThat(refused(() -> review.link(p1, link(p1, other, "10.00"), "rev")).status()).isEqualTo(409);
        assertThat(count("SELECT count(*) FROM allocation")).isEqualTo(2);
        assertThat(statusOf(p1)).isEqualTo("PROPOSED");
    }

    @Test
    void a_link_on_a_system_proposal_flags_it_edited_so_it_survives_refresh_and_edits() {
        long c = customer("Acme");
        long inv1 = invoice(c, "INV-1", "60.00", "INR");
        long inv2 = invoice(c, "INV-2", "40.00", "INR");
        long p = payment("100.00", "INR", "Acme");
        long proposal = propose(p, inv1, "60.00", MatchCase.OVERPAYMENT, "40.00");
        assertThat(jdbc.queryForObject("SELECT edited FROM proposal WHERE id = ?", Boolean.class, proposal)).isFalse();

        review.link(p, link(p, inv2, "40.00"), "rev");
        assertThat(jdbc.queryForObject("SELECT edited FROM proposal WHERE id = ?", Boolean.class, proposal)).isTrue();

        // the invoice remaining changes (another approval), the refresh run must not delete the reviewer's link
        jdbc.update("UPDATE invoice SET remaining = 70 WHERE id = ?", inv1);
        store.refreshStale();
        assertThat(count("SELECT count(*) FROM allocation WHERE payment_id = ?", p)).isEqualTo(2);
        assertThat(statusOf(p)).isEqualTo("PROPOSED");

        // a payer edit keeps the proposal, an amount edit is refused
        review.edit(p, new ReviewModels.EditRequest(version(p), "Acme Ltd", null, null, null, null, null, null, null, null), "rev");
        assertThat(statusOf(p)).isEqualTo("PROPOSED");
        assertThat(count("SELECT count(*) FROM allocation WHERE payment_id = ?", p)).isEqualTo(2);
        ReviewException e = refused(() -> review.edit(p, new ReviewModels.EditRequest(version(p), null, "90.00", null, null, null, null, null, null, null), "rev"));
        assertThat(e.status()).isEqualTo(409);
        assertThat(e.getMessage()).contains("unlink");
    }
}
