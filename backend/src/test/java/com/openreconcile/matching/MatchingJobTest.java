package com.openreconcile.matching;

import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.domain.Payment;
import com.openreconcile.domain.PaymentRepository;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
class MatchingJobTest extends MatchingTestBase {
    private static final String CUSTOMER = "Acme Traders Pvt Ltd";
    private static final String PAYER = "Acme Traders";

    @Autowired MatchingJob job;
    @Autowired ProposalEngine engine;
    @Autowired ProposalStore store;
    @Autowired PaymentRepository payments;
    @Autowired TransactionTemplate tx;

    private MatchingJob jobWith(ProposalEngine e, int batch, int cap) {
        return new MatchingJob(jdbc, e, store, tx, payments, batch, cap, 5_000, 600_000);
    }

    private Payment pay(String amount) {
        return payments.save(payment(amount, "INR", PAYER, "NEFT payment"));
    }

    private String status(long id) {
        return jdbc.queryForObject("SELECT status FROM payment WHERE id = ?", String.class, id);
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    /** Fails for one payment id, delegates for all others. */
    private static class SelectiveEngine extends ProposalEngine {
        private final ProposalEngine real;
        private final long failId;

        SelectiveEngine(ProposalEngine real, long failId) {
            super(null, null, null, null, null, null, null);
            this.real = real;
            this.failId = failId;
        }

        @Override
        public Optional<MatchProposal> propose(Payment p, Duration budget) {
            if (p.getId() == failId) throw new IllegalStateException("boom");
            return real.propose(p, budget);
        }
    }

    @Test
    void run_proposes_new_payments_and_never_approves_or_exports() {
        long c = customer(CUSTOMER);
        invoice(c, "INV-1", "100.00", "INR");
        invoice(c, "INV-2", "250.00", "INR");
        Payment a = pay("100.00");
        Payment b = pay("250.00");
        MatchRunSummary s = job.run();
        assertThat(s.refused()).isFalse();
        assertThat(s.examined()).isEqualTo(2);
        assertThat(s.proposed()).isEqualTo(2);
        assertThat(status(a.getId())).isEqualTo("PROPOSED");
        assertThat(status(b.getId())).isEqualTo("PROPOSED");
        assertThat(jdbc.queryForList("SELECT DISTINCT status FROM payment", String.class)).containsExactly("PROPOSED");
        assertThat(jdbc.queryForList("SELECT DISTINCT status FROM allocation", String.class)).containsExactly("PROPOSED");
        assertThat(count("proposal")).isEqualTo(2);
        // Invoices are untouched until a reviewer confirms.
        assertThat(jdbc.queryForObject("SELECT sum(remaining) FROM invoice", BigDecimal.class)).isEqualByComparingTo("350.00");
    }

    @Test
    void rerun_gives_the_same_proposals_and_does_not_duplicate_allocations() {
        long c = customer(CUSTOMER);
        invoice(c, "INV-1", "100.00", "INR");
        invoice(c, "INV-2", "250.00", "INR");
        invoice(c, "INV-3", "1000.00", "INR");
        pay("100.00");
        pay("250.00");
        pay("400.00");
        pay("600.00");
        job.run();
        List<Map<String, Object>> proposals = jdbc.queryForList("SELECT id, match_case, difference, confidence, fingerprint FROM proposal ORDER BY id");
        List<Map<String, Object>> allocations = jdbc.queryForList("SELECT id, payment_id, invoice_id, amount, status, proposal_id FROM allocation ORDER BY id");
        assertThat(proposals).hasSize(3);   // two exact and one multi payment

        MatchRunSummary second = job.run();
        assertThat(second.examined()).isZero();
        assertThat(second.refreshed()).isZero();
        assertThat(jdbc.queryForList("SELECT id, match_case, difference, confidence, fingerprint FROM proposal ORDER BY id")).isEqualTo(proposals);
        assertThat(jdbc.queryForList("SELECT id, payment_id, invoice_id, amount, status, proposal_id FROM allocation ORDER BY id")).isEqualTo(allocations);
    }

    @Test
    void a_proposal_is_refreshed_only_when_its_data_changed() {
        long c = customer(CUSTOMER);
        long inv = invoice(c, "INV-1", "100.00", "INR");
        Payment p = pay("100.00");
        job.run();
        long first = jdbc.queryForObject("SELECT id FROM proposal", Long.class);
        job.run();
        assertThat(jdbc.queryForObject("SELECT id FROM proposal", Long.class)).isEqualTo(first);

        jdbc.update("UPDATE invoice SET remaining = 60.00 WHERE id = ?", inv);
        MatchRunSummary s = job.run();
        assertThat(s.refreshed()).isEqualTo(1);
        assertThat(s.proposed()).isEqualTo(1);
        assertThat(count("proposal")).isEqualTo(1);
        assertThat(count("allocation")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT match_case FROM proposal", String.class)).isEqualTo("OVERPAYMENT");
        assertThat(jdbc.queryForObject("SELECT amount FROM allocation", BigDecimal.class)).isEqualByComparingTo("60.00");
        assertThat(status(p.getId())).isEqualTo("PROPOSED");
    }

    @Test
    void edited_proposals_and_decided_payments_are_never_touched() {
        long c = customer(CUSTOMER);
        long inv1 = invoice(c, "INV-1", "100.00", "INR");
        long inv2 = invoice(c, "INV-2", "250.00", "INR");
        long inv3 = invoice(c, "INV-3", "75.00", "INR");
        long inv4 = invoice(c, "INV-4", "35.00", "INR");
        Payment edited = pay("100.00");
        Payment approved = pay("250.00");
        Payment exported = pay("75.00");
        Payment unmatched = pay("35.00");
        job.run();
        jdbc.update("UPDATE proposal SET edited = TRUE WHERE id = (SELECT proposal_id FROM proposal_payment WHERE payment_id = ?)", edited.getId());
        jdbc.update("UPDATE payment SET status = 'APPROVED' WHERE id = ?", approved.getId());
        jdbc.update("UPDATE payment SET status = 'EXPORTED' WHERE id = ?", exported.getId());
        jdbc.update("UPDATE payment SET status = 'UNMATCHED' WHERE id = ?", unmatched.getId());
        for (long inv : List.of(inv1, inv2, inv3, inv4)) jdbc.update("UPDATE invoice SET remaining = remaining - 5 WHERE id = ?", inv);
        List<Map<String, Object>> before = jdbc.queryForList("SELECT * FROM proposal ORDER BY id");
        List<Map<String, Object>> allocBefore = jdbc.queryForList("SELECT * FROM allocation ORDER BY id");

        MatchRunSummary s = job.run();
        assertThat(s.refreshed()).isZero();
        assertThat(s.examined()).isZero();
        assertThat(jdbc.queryForList("SELECT * FROM proposal ORDER BY id")).isEqualTo(before);
        assertThat(jdbc.queryForList("SELECT * FROM allocation ORDER BY id")).isEqualTo(allocBefore);
        assertThat(status(edited.getId())).isEqualTo("PROPOSED");
        assertThat(status(approved.getId())).isEqualTo("APPROVED");
        assertThat(status(exported.getId())).isEqualTo("EXPORTED");
        assertThat(status(unmatched.getId())).isEqualTo("UNMATCHED");
    }

    @Test
    void non_proposable_and_return_payments_are_left_alone() {
        long c = customer(CUSTOMER);
        invoice(c, "INV-1", "100.00", "INR");
        Payment p = pay("100.00");
        jdbc.update("UPDATE payment SET proposable = false WHERE id = ?", p.getId());
        assertThat(job.run().examined()).isZero();
        assertThat(status(p.getId())).isEqualTo("NEW");
    }

    @Test
    void a_failing_payment_is_skipped_and_the_batch_continues() {
        long c = customer(CUSTOMER);
        invoice(c, "INV-1", "100.00", "INR");
        invoice(c, "INV-2", "250.00", "INR");
        invoice(c, "INV-3", "75.00", "INR");
        Payment a = pay("100.00");
        Payment bad = pay("250.00");
        Payment d = pay("75.00");
        MatchRunSummary s = jobWith(new SelectiveEngine(engine, bad.getId()), 200, 1000).run();
        assertThat(s.failed()).isEqualTo(1);
        assertThat(s.proposed()).isEqualTo(2);
        assertThat(status(a.getId())).isEqualTo("PROPOSED");
        assertThat(status(bad.getId())).isEqualTo("NEW");
        assertThat(status(d.getId())).isEqualTo("PROPOSED");
    }

    @Test
    void payments_are_processed_in_batches_up_to_the_cap_per_run() {
        long c = customer(CUSTOMER);
        for (int i = 1; i <= 5; i++) {
            invoice(c, "INV-" + i, i + "00.00", "INR");
            pay(i + "00.00");
        }
        MatchingJob small = jobWith(engine, 2, 1000);
        assertThat(small.run().proposed()).isEqualTo(5);

        jdbc.update("DELETE FROM allocation");
        jdbc.update("DELETE FROM proposal");
        jdbc.update("UPDATE payment SET status = 'NEW'");
        MatchRunSummary capped = jobWith(engine, 2, 3).run();
        assertThat(capped.examined()).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payment WHERE status = 'NEW'", Integer.class)).isEqualTo(2);
        // The next run takes the rest.
        assertThat(jobWith(engine, 2, 3).run().examined()).isEqualTo(2);
    }

    @Test
    void run_for_import_handles_only_the_payments_of_that_import() {
        long c = customer(CUSTOMER);
        invoice(c, "INV-1", "100.00", "INR");
        invoice(c, "INV-2", "250.00", "INR");
        long file = jdbc.queryForObject(
                "INSERT INTO import_file(name, sha256, kind, status, original_name) VALUES ('a.csv', 'h1', 'tabular', 'DONE', 'a.csv') RETURNING id",
                Long.class);
        Payment inFile = pay("100.00");
        jdbc.update("UPDATE payment SET import_file_id = ? WHERE id = ?", file, inFile.getId());
        Payment other = pay("250.00");
        MatchRunSummary s = job.runForImport(file);
        assertThat(s.examined()).isEqualTo(1);
        assertThat(status(inFile.getId())).isEqualTo("PROPOSED");
        assertThat(status(other.getId())).isEqualTo("NEW");
        jdbc.update("UPDATE payment SET import_file_id = NULL");
        jdbc.update("DELETE FROM import_file WHERE id = ?", file);
    }

    @Test
    void a_run_that_starts_while_another_is_going_is_refused() throws Exception {
        long c = customer(CUSTOMER);
        invoice(c, "INV-1", "100.00", "INR");
        pay("100.00");
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ProposalEngine blocking = new SelectiveEngine(engine, -1) {
            @Override
            public Optional<MatchProposal> propose(Payment p, Duration budget) {
                inside.countDown();
                try {
                    release.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return super.propose(p, budget);
            }
        };
        MatchingJob busy = jobWith(blocking, 200, 1000);
        CompletableFuture<MatchRunSummary> first = CompletableFuture.supplyAsync(busy::run);
        assertThat(inside.await(30, TimeUnit.SECONDS)).isTrue();
        MatchRunSummary refused = busy.run();
        assertThat(refused.refused()).isTrue();
        assertThat(refused.examined()).isZero();
        assertThat(busy.runForImport(1L).refused()).isTrue();
        release.countDown();
        MatchRunSummary done = first.get(30, TimeUnit.SECONDS);
        assertThat(done.refused()).isFalse();
        assertThat(done.proposed()).isEqualTo(1);
        // The lock is free again.
        assertThat(busy.run().refused()).isFalse();
    }

    @Test
    void a_multi_payment_set_is_proposed_once_and_both_payments_are_proposed() {
        long c = customer(CUSTOMER);
        invoice(c, "INV-1", "1000.00", "INR");
        Payment a = pay("400.00");
        Payment b = pay("600.00");
        MatchRunSummary s = job.run();
        assertThat(s.proposed()).isEqualTo(1);
        assertThat(status(a.getId())).isEqualTo("PROPOSED");
        assertThat(status(b.getId())).isEqualTo("PROPOSED");
        assertThat(count("proposal")).isEqualTo(1);
        assertThat(count("proposal_payment")).isEqualTo(2);
        assertThat(count("allocation")).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT match_case FROM proposal", String.class)).isEqualTo("MULTI_PAYMENT");
    }

    @Test
    void two_payments_for_one_invoice_compete_and_both_are_flagged_contested() {
        long c = customer(CUSTOMER);
        invoice(c, "INV-1", "100.00", "INR");
        pay("100.00");
        pay("100.00");
        job.run();
        assertThat(count("proposal")).isEqualTo(2);
        assertThat(jdbc.queryForList("SELECT contested FROM proposal", Boolean.class)).containsExactly(true, true);
    }

    @Test
    void nothing_plausible_stays_new_and_is_not_marked_unmatched() {
        long c = customer("Totally Different Company");
        invoice(c, "INV-9", "5000.00", "INR");
        Payment p = pay("12.34");
        MatchRunSummary s = job.run();
        assertThat(s.noProposal()).isEqualTo(1);
        assertThat(status(p.getId())).isEqualTo("NEW");
        assertThat(new ArrayList<>(jdbc.queryForList("SELECT status FROM payment", String.class))).containsExactly("NEW");
    }

    @Test
    void a_run_stops_at_its_wall_clock_cap_and_the_next_run_continues() {
        long c = customer(CUSTOMER);
        for (int i = 1; i <= 10; i++) {
            invoice(c, "INV-" + i, i + "00.00", "INR");
            pay(i + "00.00");
        }
        ProposalEngine slow = new SelectiveEngine(engine, -1) {
            @Override
            public Optional<MatchProposal> propose(Payment p, Duration budget) {
                try {
                    Thread.sleep(40);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return super.propose(p, budget);
            }
        };
        MatchingJob capped = new MatchingJob(jdbc, slow, store, tx, payments, 200, 1000, 5_000, 150);
        MatchRunSummary first = capped.run();
        assertThat(first.stoppedEarly()).isTrue();
        assertThat(first.examined()).isBetween(1, 9);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payment WHERE status = 'NEW'", Integer.class)).isPositive();
        MatchingJob uncapped = jobWith(engine, 200, 1000);
        MatchRunSummary rest = uncapped.run();
        assertThat(rest.stoppedEarly()).isFalse();
        assertThat(first.examined() + rest.examined()).isEqualTo(10);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payment WHERE status = 'NEW'", Integer.class)).isZero();
    }

    @Test
    void an_import_run_that_was_refused_is_run_once_the_lock_is_free() throws Exception {
        long c = customer(CUSTOMER);
        invoice(c, "INV-1", "100.00", "INR");
        invoice(c, "INV-2", "250.00", "INR");
        Payment first = pay("100.00");
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ProposalEngine blocking = new SelectiveEngine(engine, -1) {
            @Override
            public Optional<MatchProposal> propose(Payment p, Duration budget) {
                inside.countDown();
                try {
                    release.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return super.propose(p, budget);
            }
        };
        MatchingJob busy = jobWith(blocking, 200, 1000);
        CompletableFuture<MatchRunSummary> running = CompletableFuture.supplyAsync(busy::run);
        assertThat(inside.await(30, TimeUnit.SECONDS)).isTrue();
        // The import lands after the running job has read its batch, so that run cannot see these payments.
        long file = jdbc.queryForObject(
                "INSERT INTO import_file(name, sha256, kind, status, original_name) VALUES ('q.csv', 'hq', 'tabular', 'DONE', 'q.csv') RETURNING id",
                Long.class);
        Payment late = pay("250.00");
        jdbc.update("UPDATE payment SET import_file_id = ? WHERE id = ?", file, late.getId());
        assertThat(busy.runForImport(file).refused()).isTrue();
        release.countDown();
        running.get(30, TimeUnit.SECONDS);
        assertThat(status(first.getId())).isEqualTo("PROPOSED");
        assertThat(status(late.getId())).as("the refused import run was repeated after the lock freed").isEqualTo("PROPOSED");
        jdbc.update("UPDATE payment SET import_file_id = NULL");
        jdbc.update("DELETE FROM import_file WHERE id = ?", file);
    }
}
