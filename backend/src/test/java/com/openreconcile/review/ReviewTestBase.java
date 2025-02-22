package com.openreconcile.review;

import com.openreconcile.AbstractPostgresTest;
import com.openreconcile.admin.SettingKey;
import com.openreconcile.admin.SettingsService;
import com.openreconcile.matching.MatchCase;
import com.openreconcile.matching.MatchProposal;
import com.openreconcile.matching.MatchProposal.ProposedAllocation;
import com.openreconcile.matching.ProposalStore;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Empties the tables the review touches and offers small builders for payments, invoices and proposals. */
@SpringBootTest
abstract class ReviewTestBase extends AbstractPostgresTest {
    static final LocalDate DAY = LocalDate.of(2025, 1, 15);

    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected ReviewService review;
    @Autowired protected ProposalStore store;
    @Autowired protected TransactionTemplate tx;
    @Autowired protected SettingsService settings;

    @BeforeEach
    void emptyTables() {
        jdbc.update("DELETE FROM allocation");
        jdbc.update("DELETE FROM proposal");
        jdbc.update("DELETE FROM payment");
        jdbc.update("DELETE FROM invoice");
        jdbc.update("DELETE FROM customer");
        jdbc.update("DELETE FROM import_file");
        jdbc.update("DELETE FROM audit_log WHERE action LIKE 'REVIEW_%'");
        settings.apply(Map.of(SettingKey.ENABLED_CURRENCIES.name(), "INR,USD",
                SettingKey.DEFAULT_CURRENCY.name(), "INR", SettingKey.AMOUNT_TOLERANCE.name(), "0.00"), "test");
    }

    protected long customer(String name) {
        return jdbc.queryForObject("INSERT INTO customer(external_ref, name) VALUES (?, ?) RETURNING id", Long.class,
                "C-" + System.nanoTime(), name);
    }

    protected long invoice(long customerId, String number, String amount, String currency) {
        return jdbc.queryForObject(
                "INSERT INTO invoice(customer_id, number, amount, currency, issue_date, due_date, remaining)"
                        + " VALUES (?, ?, ?::numeric, ?, ?, ?, ?::numeric) RETURNING id", Long.class,
                customerId, number, amount, currency, DAY.minusDays(20), DAY.plusDays(5), amount);
    }

    protected long payment(String amount, String currency, String payer) {
        return jdbc.queryForObject(
                "INSERT INTO payment(source, amount, currency, date, payer, utr, status, return_entry, proposable)"
                        + " VALUES ('STATEMENT', ?::numeric, ?, ?, ?, ?, 'NEW', false, true) RETURNING id", Long.class,
                amount, currency, DAY, payer, "UTR" + System.nanoTime());
    }

    /** One payment proposed to one invoice, saved like the matching job does. */
    protected long propose(long paymentId, long invoiceId, String amount, MatchCase c, String difference) {
        return proposeSplit(c, difference, List.of(paymentId), List.of(new ProposedAllocation(paymentId, invoiceId, new BigDecimal(amount))));
    }

    protected long proposeSplit(MatchCase c, String difference, List<Long> paymentIds, List<ProposedAllocation> allocations) {
        MatchProposal p = new MatchProposal(paymentIds, allocations, c, new BigDecimal(difference), 0.9, List.of("test"), false);
        return tx.execute(s -> store.save(p));
    }

    protected ReviewModels.ApproveRequest plainApprove() {
        return new ReviewModels.ApproveRequest(null, null, null, null);
    }

    protected String statusOf(long paymentId) {
        return jdbc.queryForObject("SELECT status FROM payment WHERE id = ?", String.class, paymentId);
    }

    protected BigDecimal remaining(long invoiceId) {
        return jdbc.queryForObject("SELECT remaining FROM invoice WHERE id = ?", BigDecimal.class, invoiceId);
    }

    protected long version(long paymentId) {
        return jdbc.queryForObject("SELECT version FROM payment WHERE id = ?", Long.class, paymentId);
    }

    protected int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    protected ReviewException refused(Runnable action) {
        try {
            action.run();
        } catch (ReviewException e) {
            return e;
        }
        throw new AssertionError("expected the review to refuse");
    }
}
