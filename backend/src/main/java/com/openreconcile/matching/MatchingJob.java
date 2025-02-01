package com.openreconcile.matching;

import com.openreconcile.domain.Payment;
import com.openreconcile.domain.PaymentRepository;
import com.openreconcile.domain.PaymentStatus;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Turns NEW payments into proposals. A person always confirms: the job only sets payments to PROPOSED. It
 * never approves, rejects, exports or edits anything, and it never touches a payment that is not NEW.
 *
 * <p><b>Idempotence.</b> A run first removes stale proposals ({@link ProposalStore#refreshStale()}: only
 * when the payments or invoices of a proposal changed, never an edited one, never when a payment is no longer
 * PROPOSED), which sends their payments back to NEW. It then proposes for every NEW, proposable payment in
 * id order. A payment with nothing plausible stays NEW so a later run tries again once more invoices exist.
 * Running twice in a row therefore changes nothing the second time.
 *
 * <p><b>Failure isolation.</b> Each payment has its own transaction. An error is logged with the payment id
 * and the payment is skipped. A payment that is taken by another proposal in the meantime is skipped too.
 *
 * <p><b>Bounds.</b> Payments are read in batches ({@code app.matching.batch-size}, 200), at most
 * {@code app.matching.max-per-run} (10,000) per run, and each payment gets a time budget
 * ({@code app.matching.payment-budget-ms}, 2000) for the combination searches.
 *
 * <p><b>One run at a time.</b> A second call while a run is going returns a refused summary at once. Payments
 * that arrive then are picked up by the next run (the schedule is {@code app.matching.cron}, every 10 minutes
 * by default, {@code -} switches it off).
 */
@Component
public class MatchingJob implements MatchRunner {
    private static final Logger log = LoggerFactory.getLogger(MatchingJob.class);

    private enum Outcome { PROPOSED, NO_PROPOSAL, SKIPPED }

    private final JdbcTemplate jdbc;
    private final ProposalEngine engine;
    private final ProposalStore store;
    private final TransactionTemplate tx;
    private final PaymentRepository payments;
    private final int batchSize;
    private final int maxPerRun;
    private final Duration budget;
    private final AtomicBoolean running = new AtomicBoolean();

    @Autowired
    public MatchingJob(JdbcTemplate jdbc, ProposalEngine engine, ProposalStore store, TransactionTemplate tx,
                       PaymentRepository payments,
                       @Value("${app.matching.batch-size:200}") int batchSize,
                       @Value("${app.matching.max-per-run:10000}") int maxPerRun,
                       @Value("${app.matching.payment-budget-ms:2000}") long budgetMillis) {
        this.jdbc = jdbc;
        this.engine = engine;
        this.store = store;
        this.tx = tx;
        this.payments = payments;
        this.batchSize = Math.max(1, batchSize);
        this.maxPerRun = Math.max(1, maxPerRun);
        this.budget = Duration.ofMillis(Math.max(1, budgetMillis));
    }

    @Scheduled(cron = "${app.matching.cron:0 */10 * * * *}")
    void scheduled() {
        MatchRunSummary s = run();
        if (!s.refused()) log.info("matching run: {}", s);
    }

    /** All NEW proposable payments. */
    public MatchRunSummary run() {
        return execute(null);
    }

    /** Only the payments created by one import. */
    @Override
    public MatchRunSummary runForImport(long importFileId) {
        return execute(importFileId);
    }

    private MatchRunSummary execute(Long importFileId) {
        if (!running.compareAndSet(false, true)) {
            log.info("matching run refused: another run is in progress");
            return MatchRunSummary.refusedRun();
        }
        try {
            int refreshed = store.refreshStale();
            int examined = 0;
            int proposed = 0;
            int none = 0;
            int skipped = 0;
            int failed = 0;
            long lastId = 0;
            while (examined < maxPerRun) {
                List<Long> ids = nextBatch(lastId, Math.min(batchSize, maxPerRun - examined), importFileId);
                if (ids.isEmpty()) break;
                for (long id : ids) {
                    lastId = id;
                    examined++;
                    try {
                        Outcome o = processOne(id);
                        switch (o) {
                            case PROPOSED -> proposed++;
                            case NO_PROPOSAL -> none++;
                            case SKIPPED -> skipped++;
                        }
                    } catch (ProposalStore.ProposalConflictException e) {
                        skipped++;
                    } catch (Exception e) {
                        failed++;
                        log.error("matching failed for payment {}, skipped: {}", id, e.toString());
                        log.debug("matching failure detail for payment {}", id, e);
                    }
                }
            }
            return new MatchRunSummary(examined, proposed, none, skipped, failed, refreshed, false);
        } finally {
            running.set(false);
        }
    }

    private List<Long> nextBatch(long afterId, int limit, Long importFileId) {
        String base = "SELECT id FROM payment WHERE status = 'NEW' AND proposable AND NOT return_entry"
                + " AND NOT needs_manual_entry AND id > ?";
        if (importFileId == null) {
            return jdbc.queryForList(base + " ORDER BY id LIMIT ?", Long.class, afterId, limit);
        }
        return jdbc.queryForList(base + " AND import_file_id = ? ORDER BY id LIMIT ?", Long.class, afterId, importFileId, limit);
    }

    private Outcome processOne(long id) {
        return tx.execute(status -> {
            Payment p = payments.findById(id).orElse(null);
            if (p == null || p.getStatus() != PaymentStatus.NEW || !p.isProposable()) return Outcome.SKIPPED;
            Optional<MatchProposal> proposal = engine.propose(p, budget);
            if (proposal.isEmpty()) return Outcome.NO_PROPOSAL;
            store.save(proposal.get());
            return Outcome.PROPOSED;
        });
    }
}
