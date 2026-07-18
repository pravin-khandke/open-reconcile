package com.openreconcile.audit;

import com.openreconcile.AbstractPostgresTest;
import com.openreconcile.admin.AuditService;
import com.openreconcile.admin.SettingKey;
import com.openreconcile.admin.SettingsService;
import com.openreconcile.matching.MatchCase;
import com.openreconcile.matching.MatchProposal;
import com.openreconcile.matching.MatchProposal.ProposedAllocation;
import com.openreconcile.matching.ProposalStore;
import com.openreconcile.review.ReviewModels.ApproveRequest;
import com.openreconcile.review.ReviewService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Empties match history and audit tables and offers builders for payments, invoices and proposals. */
@SpringBootTest
abstract class AuditTestBase extends AbstractPostgresTest {
    static final LocalDate DAY = LocalDate.of(2025, 1, 15);

    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected SettingsService settings;
    @Autowired protected ProposalStore store;
    @Autowired protected TransactionTemplate tx;
    @Autowired protected ReviewService review;
    @Autowired protected MatchHistoryRecorder history;
    @Autowired protected MatchHistoryService historyService;
    @Autowired protected MatchAuditService audit;
    @Autowired protected MatchAuditRepository auditRepo;
    @Autowired protected AuditService auditLog;

    @BeforeEach
    void emptyAuditTables() {
        jdbc.update("DELETE FROM match_audit_finding");
        jdbc.update("DELETE FROM match_audit_run");
        jdbc.update("DELETE FROM match_history");
        jdbc.update("DELETE FROM allocation");
        jdbc.update("DELETE FROM proposal");
        jdbc.update("DELETE FROM payment");
        jdbc.update("DELETE FROM invoice");
        jdbc.update("DELETE FROM customer");
        jdbc.update("DELETE FROM import_file");
        jdbc.update("DELETE FROM audit_log WHERE action LIKE 'AUDIT_FINDING_%'");
        settings.apply(Map.of(
                SettingKey.OCR_ENGINE.name(), SettingKey.OCR_ENGINE.defaultValue(),
                SettingKey.AI_AUDIT_ENABLED.name(), SettingKey.AI_AUDIT_ENABLED.defaultValue(),
                SettingKey.AI_AUDIT_MAX_RECORDS.name(), SettingKey.AI_AUDIT_MAX_RECORDS.defaultValue(),
                SettingKey.AMOUNT_TOLERANCE.name(), SettingKey.AMOUNT_TOLERANCE.defaultValue(),
                SettingKey.DATE_WINDOW_DAYS.name(), SettingKey.DATE_WINDOW_DAYS.defaultValue(),
                SettingKey.CONFIDENCE_LOW.name(), SettingKey.CONFIDENCE_LOW.defaultValue(),
                SettingKey.CONFIDENCE_HIGH.name(), SettingKey.CONFIDENCE_HIGH.defaultValue()), "test");
    }

    protected long customer(String name) {
        return jdbc.queryForObject("INSERT INTO customer(external_ref, name) VALUES (?, ?) RETURNING id", Long.class,
                "C-" + System.nanoTime(), name);
    }

    protected long invoice(long customerId, String number, String amount, String currency) {
        return invoice(customerId, number, amount, currency, DAY.minusDays(20), DAY.plusDays(5));
    }

    protected long invoice(long customerId, String number, String amount, String currency, LocalDate issue, LocalDate due) {
        return jdbc.queryForObject("INSERT INTO invoice(customer_id, number, amount, currency, issue_date, due_date, remaining)"
                        + " VALUES (?, ?, ?::numeric, ?, ?, ?, ?::numeric) RETURNING id", Long.class,
                customerId, number, amount, currency, issue, due, amount);
    }

    protected long payment(String amount, String currency, String payer) {
        return payment(amount, currency, payer, DAY, "UTR" + System.nanoTime(), true, false, false);
    }

    protected long payment(String amount, String currency, String payer, LocalDate date, String utr,
                           boolean proposable, boolean returnEntry, boolean needsManual) {
        return jdbc.queryForObject("INSERT INTO payment(source, amount, currency, date, payer, utr, status, return_entry,"
                        + " proposable, needs_manual_entry) VALUES ('STATEMENT', ?::numeric, ?, ?, ?, ?, 'NEW', ?, ?, ?)"
                        + " RETURNING id", Long.class, amount, currency, date, payer, utr, returnEntry, proposable,
                needsManual);
    }

    protected long propose(long paymentId, long invoiceId, String amount, MatchCase matchCase, String difference,
                           double confidence) {
        MatchProposal p = new MatchProposal(List.of(paymentId),
                List.of(new ProposedAllocation(paymentId, invoiceId, new BigDecimal(amount))), matchCase,
                new BigDecimal(difference), confidence, List.of("test evidence"), false);
        return tx.execute(s -> store.save(p));
    }

    protected long proposeExact(long paymentId, long invoiceId, String amount) {
        return propose(paymentId, invoiceId, amount, MatchCase.EXACT, "0", 0.95);
    }

    /** A clean exact match: invoice 100 USD, payment 100 USD from the same customer name, approved. */
    protected long[] cleanApprovedMatch() {
        long customer = customer("Acme Traders");
        long invoice = invoice(customer, "INV-1", "100.0000", "USD");
        long payment = payment("100.0000", "USD", "Acme Traders");
        long proposal = proposeExact(payment, invoice, "100.0000");
        long version = version(payment);
        review.approve(payment, new ApproveRequest(version, false, false, false), "alice");
        return new long[] {payment, invoice, proposal};
    }

    protected long version(long paymentId) {
        return jdbc.queryForObject("SELECT version FROM payment WHERE id = ?", Long.class, paymentId);
    }
}
