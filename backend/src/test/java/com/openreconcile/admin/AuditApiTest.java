package com.openreconcile.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.openreconcile.auth.Role;
import com.openreconcile.matching.MatchCase;
import com.openreconcile.matching.MatchProposal;
import com.openreconcile.matching.ProposalStore;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MvcResult;

class AuditApiTest extends AdminTestBase {
    @Autowired ProposalStore store;
    @Autowired SettingsService settings;
    @Autowired org.springframework.transaction.support.TransactionTemplate tx;

    private long paymentId;

    @BeforeEach
    void cleanAuditTables() {
        jdbc.update("DELETE FROM match_audit_finding");
        jdbc.update("DELETE FROM match_audit_run");
        jdbc.update("DELETE FROM match_history");
        jdbc.update("DELETE FROM allocation");
        jdbc.update("DELETE FROM proposal");
        jdbc.update("DELETE FROM payment");
        jdbc.update("DELETE FROM invoice");
        jdbc.update("DELETE FROM customer");
        jdbc.update("DELETE FROM import_file");
        settings.apply(Map.of(SettingKey.AI_AUDIT_ENABLED.name(), SettingKey.AI_AUDIT_ENABLED.defaultValue(),
                SettingKey.AI_AUDIT_MAX_RECORDS.name(), SettingKey.AI_AUDIT_MAX_RECORDS.defaultValue(),
                SettingKey.OCR_ENGINE.name(), SettingKey.OCR_ENGINE.defaultValue()), "test");
    }

    /** An anomalous proposed match: USD invoice paid by an INR payment from an unrelated payer with low confidence. */
    private void seedMatch() {
        long customer = jdbc.queryForObject("INSERT INTO customer(external_ref, name) VALUES ('C-1', 'Acme Traders') RETURNING id", Long.class);
        long invoice = jdbc.queryForObject("INSERT INTO invoice(customer_id, number, amount, currency, issue_date, due_date, remaining)"
                        + " VALUES (?, 'INV-1', 100.0000, 'USD', '2024-12-26', '2025-01-20', 100.0000) RETURNING id", Long.class, customer);
        paymentId = jdbc.queryForObject("INSERT INTO payment(source, amount, currency, date, payer, utr, status, return_entry, proposable)"
                        + " VALUES ('STATEMENT', 100.0000, 'INR', '2025-01-15', 'Wrong Person', 'UTR-1', 'NEW', false, true) RETURNING id",
                Long.class);
        tx.execute(s -> store.save(new MatchProposal(List.of(paymentId),
                List.of(new MatchProposal.ProposedAllocation(paymentId, invoice, new BigDecimal("100.0000"))),
                MatchCase.EXACT, BigDecimal.ZERO, 0.50, List.of("evidence line"), false)));
    }
}
