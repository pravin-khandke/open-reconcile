package com.openreconcile.matching;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.openreconcile.domain.Payment;
import com.openreconcile.domain.PaymentRepository;
import com.openreconcile.matching.MatchProposal.ProposedAllocation;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
class ProposalStoreTest extends MatchingTestBase {
    @Autowired ProposalStore store;
    @Autowired PaymentRepository payments;
    @Autowired TransactionTemplate tx;

    private long pay(String amount) {
        return payments.save(payment(amount, "INR", "Acme Traders", "neft")).getId();
    }

    private static MatchProposal proposal(MatchCase c, List<Long> paymentIds, List<ProposedAllocation> allocs, String diff) {
        return new MatchProposal(paymentIds, allocs, c, new BigDecimal(diff), 0.8, List.of("evidence line"), false);
    }

    private long save(MatchProposal p) {
        return tx.execute(s -> store.save(p));
    }

    private String status(long paymentId) {
        return jdbc.queryForObject("SELECT status FROM payment WHERE id = ?", String.class, paymentId);
    }

    @Test
    void saving_marks_the_payment_proposed_and_stores_unconfirmed_allocations() {
        long c = customer("Acme Traders");
        long inv = invoice(c, "INV-1", "100.00", "INR");
        long p = pay("100.00");
        long id = save(proposal(MatchCase.EXACT, List.of(p), List.of(new ProposedAllocation(p, inv, new BigDecimal("100.00"))), "0"));

        assertThat(status(p)).isEqualTo("PROPOSED");
        assertThat(jdbc.queryForList("SELECT status FROM allocation WHERE proposal_id = ?", String.class, id))
                .containsExactly("PROPOSED");
        assertThat(jdbc.queryForObject("SELECT match_case FROM proposal WHERE id = ?", String.class, id)).isEqualTo("EXACT");
        assertThat(jdbc.queryForObject("SELECT edited FROM proposal WHERE id = ?", Boolean.class, id)).isFalse();
        assertThat(jdbc.queryForObject("SELECT contested FROM proposal WHERE id = ?", Boolean.class, id)).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM proposal_payment WHERE proposal_id = ?", Integer.class, id)).isEqualTo(1);
        // The invoice itself is not touched: confirming is a later step.
        assertThat(jdbc.queryForObject("SELECT remaining FROM invoice WHERE id = ?", BigDecimal.class, inv)).isEqualByComparingTo("100.00");
    }

    @Test
    void a_payment_that_is_no_longer_new_cannot_be_proposed_and_nothing_is_saved() {
        long c = customer("Acme Traders");
        long inv = invoice(c, "INV-1", "100.00", "INR");
        long p = pay("100.00");
        jdbc.update("UPDATE payment SET status = 'APPROVED' WHERE id = ?", p);
        assertThatThrownBy(() -> save(proposal(MatchCase.EXACT, List.of(p),
                List.of(new ProposedAllocation(p, inv, new BigDecimal("100.00"))), "0")))
                .isInstanceOf(ProposalStore.ProposalConflictException.class);
        assertThat(status(p)).isEqualTo("APPROVED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM proposal", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM allocation", Integer.class)).isZero();
    }

    @Test
    void a_multi_payment_proposal_with_one_taken_payment_saves_nothing_for_the_others() {
        long c = customer("Acme Traders");
        long inv = invoice(c, "INV-1", "100.00", "INR");
        long a = pay("40.00");
        long b = pay("60.00");
        jdbc.update("UPDATE payment SET status = 'PROPOSED' WHERE id = ?", b);
        assertThatThrownBy(() -> save(proposal(MatchCase.MULTI_PAYMENT, List.of(a, b), List.of(
                new ProposedAllocation(a, inv, new BigDecimal("40.00")), new ProposedAllocation(b, inv, new BigDecimal("60.00"))), "0")))
                .isInstanceOf(ProposalStore.ProposalConflictException.class);
        assertThat(status(a)).isEqualTo("NEW");
    }

    @Test
    void an_allocation_above_the_invoice_remaining_is_refused() {
        long c = customer("Acme Traders");
        long inv = invoice(c, "INV-1", "100.00", "INR");
        long p = pay("150.00");
        assertThatThrownBy(() -> save(proposal(MatchCase.OVERPAYMENT, List.of(p),
                List.of(new ProposedAllocation(p, inv, new BigDecimal("150.00"))), "0")))
                .isInstanceOf(ProposalStore.ProposalConflictException.class);
        assertThat(status(p)).isEqualTo("NEW");
    }

    @Test
    void two_proposals_for_one_invoice_are_both_flagged_contested() {
        long c = customer("Acme Traders");
        long inv = invoice(c, "INV-1", "100.00", "INR");
        long p1 = pay("100.00");
        long p2 = pay("100.00");
        long id1 = save(proposal(MatchCase.EXACT, List.of(p1), List.of(new ProposedAllocation(p1, inv, new BigDecimal("100.00"))), "0"));
        assertThat(jdbc.queryForObject("SELECT contested FROM proposal WHERE id = ?", Boolean.class, id1)).isFalse();
        long id2 = save(proposal(MatchCase.EXACT, List.of(p2), List.of(new ProposedAllocation(p2, inv, new BigDecimal("100.00"))), "0"));
        for (long id : List.of(id1, id2)) {
            assertThat(jdbc.queryForObject("SELECT contested FROM proposal WHERE id = ?", Boolean.class, id)).isTrue();
            assertThat(jdbc.queryForObject("SELECT evidence FROM proposal WHERE id = ?", String.class, id))
                    .contains("contested: invoice " + inv + " is also proposed to payment ");
        }
        assertThat(jdbc.queryForObject("SELECT evidence FROM proposal WHERE id = ?", String.class, id1)).contains("evidence line");
        // Each allocation is still capped by the remaining at proposal time.
        assertThat(jdbc.queryForObject("SELECT max(amount) FROM allocation", BigDecimal.class)).isEqualByComparingTo("100.00");
    }

    @Test
    void unchanged_proposals_are_not_refreshed() {
        long c = customer("Acme Traders");
        long inv = invoice(c, "INV-1", "100.00", "INR");
        long p = pay("100.00");
        long id = save(proposal(MatchCase.EXACT, List.of(p), List.of(new ProposedAllocation(p, inv, new BigDecimal("100.00"))), "0"));
        assertThat(store.refreshStale()).isZero();
        assertThat(status(p)).isEqualTo("PROPOSED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM proposal WHERE id = ?", Integer.class, id)).isEqualTo(1);
    }

    @Test
    void a_changed_invoice_makes_the_proposal_stale_and_returns_the_payment_to_new() {
        long c = customer("Acme Traders");
        long inv = invoice(c, "INV-1", "100.00", "INR");
        long p = pay("100.00");
        long id = save(proposal(MatchCase.EXACT, List.of(p), List.of(new ProposedAllocation(p, inv, new BigDecimal("100.00"))), "0"));
        jdbc.update("UPDATE invoice SET remaining = 60.00 WHERE id = ?", inv);
        assertThat(store.refreshStale()).isEqualTo(1);
        assertThat(status(p)).isEqualTo("NEW");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM proposal WHERE id = ?", Integer.class, id)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM allocation", Integer.class)).isZero();
    }

    @Test
    void an_edited_proposal_is_never_refreshed() {
        long c = customer("Acme Traders");
        long inv = invoice(c, "INV-1", "100.00", "INR");
        long p = pay("100.00");
        long id = save(proposal(MatchCase.EXACT, List.of(p), List.of(new ProposedAllocation(p, inv, new BigDecimal("100.00"))), "0"));
        jdbc.update("UPDATE proposal SET edited = TRUE WHERE id = ?", id);
        jdbc.update("UPDATE invoice SET remaining = 60.00 WHERE id = ?", inv);
        assertThat(store.refreshStale()).isZero();
        assertThat(status(p)).isEqualTo("PROPOSED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM allocation WHERE proposal_id = ?", Integer.class, id)).isEqualTo(1);
    }

    @Test
    void a_proposal_whose_payment_the_reviewer_already_decided_is_left_alone() {
        long c = customer("Acme Traders");
        long inv = invoice(c, "INV-1", "100.00", "INR");
        long p = pay("100.00");
        long id = save(proposal(MatchCase.EXACT, List.of(p), List.of(new ProposedAllocation(p, inv, new BigDecimal("100.00"))), "0"));
        for (String decided : List.of("APPROVED", "EXPORTED", "UNMATCHED")) {
            jdbc.update("UPDATE payment SET status = ? WHERE id = ?", decided, p);
            jdbc.update("UPDATE invoice SET remaining = remaining - 1 WHERE id = ?", inv);
            assertThat(store.refreshStale()).isZero();
            assertThat(status(p)).isEqualTo(decided);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM proposal WHERE id = ?", Integer.class, id)).isEqualTo(1);
        }
    }

    @Test
    void removing_one_of_two_contested_proposals_clears_the_flag_on_the_other() {
        long c = customer("Acme Traders");
        long inv = invoice(c, "INV-1", "100.00", "INR");
        long p1 = pay("100.00");
        long p2 = pay("100.00");
        long id1 = save(proposal(MatchCase.EXACT, List.of(p1), List.of(new ProposedAllocation(p1, inv, new BigDecimal("100.00"))), "0"));
        long id2 = save(proposal(MatchCase.EXACT, List.of(p2), List.of(new ProposedAllocation(p2, inv, new BigDecimal("100.00"))), "0"));
        assertThat(jdbc.queryForObject("SELECT contested FROM proposal WHERE id = ?", Boolean.class, id1)).isTrue();
        // Only the first proposal is stale: the second keeps its payment but its own fingerprint is unchanged.
        jdbc.update("UPDATE payment SET amount = 99.00 WHERE id = ?", p1);
        assertThat(store.refreshStale()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM proposal WHERE id = ?", Integer.class, id1)).isZero();
        assertThat(jdbc.queryForObject("SELECT contested FROM proposal WHERE id = ?", Boolean.class, id2)).isFalse();
        assertThat(jdbc.queryForObject("SELECT evidence FROM proposal WHERE id = ?", String.class, id2))
                .doesNotContain("contested").contains("evidence line");
        assertThat(status(p1)).isEqualTo("NEW");
        assertThat(status(p2)).isEqualTo("PROPOSED");
    }

    @Test
    void a_revert_after_an_approval_landed_leaves_the_proposal_and_confirmed_allocations_alone() {
        long c = customer("Acme Traders");
        long inv = invoice(c, "INV-1", "100.00", "INR");
        long p = pay("100.00");
        long id = save(proposal(MatchCase.EXACT, List.of(p), List.of(new ProposedAllocation(p, inv, new BigDecimal("100.00"))), "0"));
        // The reviewer's approval commits after the stale candidate query and before the revert.
        jdbc.update("UPDATE payment SET status = 'APPROVED' WHERE id = ?", p);
        jdbc.update("UPDATE allocation SET status = 'CONFIRMED' WHERE proposal_id = ?", id);

        Boolean reverted = tx.execute(s -> store.revert(id, s));
        assertThat(reverted).isFalse();
        assertThat(status(p)).isEqualTo("APPROVED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM proposal WHERE id = ?", Integer.class, id)).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT status FROM allocation WHERE proposal_id = ?", String.class, id))
                .containsExactly("CONFIRMED");
    }

    @Test
    void a_confirmed_allocation_blocks_the_revert_even_when_the_payment_still_reads_proposed() {
        long c = customer("Acme Traders");
        long inv = invoice(c, "INV-1", "100.00", "INR");
        long p = pay("100.00");
        long id = save(proposal(MatchCase.EXACT, List.of(p), List.of(new ProposedAllocation(p, inv, new BigDecimal("100.00"))), "0"));
        jdbc.update("UPDATE allocation SET status = 'CONFIRMED' WHERE proposal_id = ?", id);
        Boolean reverted = tx.execute(s -> store.revert(id, s));
        assertThat(reverted).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM proposal WHERE id = ?", Integer.class, id)).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT status FROM allocation WHERE proposal_id = ?", String.class, id))
                .containsExactly("CONFIRMED");
        assertThat(status(p)).isEqualTo("PROPOSED");
    }

    @Test
    void the_database_refuses_to_delete_a_proposal_that_still_has_allocations() {
        long c = customer("Acme Traders");
        long inv = invoice(c, "INV-1", "100.00", "INR");
        long p = pay("100.00");
        long id = save(proposal(MatchCase.EXACT, List.of(p), List.of(new ProposedAllocation(p, inv, new BigDecimal("100.00"))), "0"));
        assertThatThrownBy(() -> jdbc.update("DELETE FROM proposal WHERE id = ?", id))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM allocation WHERE proposal_id = ?", Integer.class, id)).isEqualTo(1);
    }

    @Test
    void a_normal_revert_removes_the_proposed_allocations_and_the_proposal() {
        long c = customer("Acme Traders");
        long inv = invoice(c, "INV-1", "100.00", "INR");
        long p = pay("100.00");
        long id = save(proposal(MatchCase.EXACT, List.of(p), List.of(new ProposedAllocation(p, inv, new BigDecimal("100.00"))), "0"));
        Boolean reverted = tx.execute(s -> store.revert(id, s));
        assertThat(reverted).isTrue();
        assertThat(status(p)).isEqualTo("NEW");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM allocation", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM proposal", Integer.class)).isZero();
    }

    @Test
    void writers_saving_proposals_over_the_same_payments_in_opposite_order_never_deadlock() throws Exception {
        for (int round = 0; round < 15; round++) {
            long c = customer("Acme Traders");
            long inv = invoice(c, "INV-" + round, "100.00", "INR");
            long p1 = pay("60.00");
            long p2 = pay("40.00");
            var a = List.of(new ProposedAllocation(p1, inv, new BigDecimal("60.00")), new ProposedAllocation(p2, inv, new BigDecimal("40.00")));
            var forward = proposal(MatchCase.MULTI_PAYMENT, List.of(p1, p2), a, "0");
            var backward = proposal(MatchCase.MULTI_PAYMENT, List.of(p2, p1), a, "0");
            var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
            var go = new java.util.concurrent.CountDownLatch(1);
            var results = new java.util.ArrayList<java.util.concurrent.Future<String>>();
            for (MatchProposal mp : List.of(forward, backward)) {
                results.add(pool.submit(() -> {
                    go.await();
                    try {
                        save(mp);
                        return "saved";
                    } catch (ProposalStore.ProposalConflictException e) {
                        return "conflict";
                    }
                }));
            }
            go.countDown();
            var outcome = new java.util.ArrayList<String>();
            for (var f : results) outcome.add(f.get(30, java.util.concurrent.TimeUnit.SECONDS));
            pool.shutdownNow();
            assertThat(outcome).containsExactlyInAnyOrder("saved", "conflict");
        }
    }
}
