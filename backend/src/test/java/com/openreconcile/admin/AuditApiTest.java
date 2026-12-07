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

    @Test
    void audit_endpoints_need_a_session_and_reviewers_can_use_them() throws Exception {
        seedMatch();
        mvc.perform(get("/api/audit/history")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/audit/rules")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/audit/findings")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/audit/runs")).andExpect(status().isUnauthorized());

        MockHttpSession reviewer = login("rita", Role.REVIEWER);
        mvc.perform(get("/api/audit/history").session(reviewer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].event").value("PROPOSED"))
                .andExpect(jsonPath("$.content[0].paymentIds[0]").value(paymentId))
                .andExpect(jsonPath("$.content[0].source").value("MATCHING_JOB"));
        mvc.perform(get("/api/audit/rules").session(reviewer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(org.hamcrest.Matchers.greaterThanOrEqualTo(20)))
                .andExpect(jsonPath("$[?(@.code == 'CURRENCY_MISMATCH')]").exists());
    }

    @Test
    void history_filters_by_payment_proposal_invoice_and_event() throws Exception {
        seedMatch();
        long proposalId = jdbc.queryForObject("SELECT id FROM proposal", Long.class);
        MockHttpSession reviewer = login("rita", Role.REVIEWER);
        long historyId = jdbc.queryForObject("SELECT id FROM match_history", Long.class);

        mvc.perform(get("/api/audit/history?paymentId=" + paymentId).session(reviewer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(get("/api/audit/history?proposalId=" + proposalId + "&event=PROPOSED").session(reviewer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(get("/api/audit/history?event=APPROVED").session(reviewer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(get("/api/audit/history/" + historyId).session(reviewer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.id").value(historyId))
                .andExpect(jsonPath("$.payload.event").value("PROPOSED"))
                .andExpect(jsonPath("$.payload.payments[0].id").value(paymentId))
                .andExpect(jsonPath("$.payload.invoices[0].number").value("INV-1"))
                .andExpect(jsonPath("$.payload.extras").exists());
    }

    @Test
    void running_the_audit_returns_findings_and_stores_the_run() throws Exception {
        seedMatch();
        MockHttpSession reviewer = login("rita", Role.REVIEWER);
        MvcResult result = mvc.perform(post("/api/audit/runs").session(reviewer)
                        .header("X-Requested-With", "XMLHttpRequest")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.run.recordsScanned").value(1))
                .andExpect(jsonPath("$.run.aiStatus").value("DISABLED"))
                .andExpect(jsonPath("$.run.aiFindings").value(0))
                .andExpect(jsonPath("$.run.requestedBy").value("rita"))
                .andExpect(jsonPath("$.findings[?(@.ruleCode == 'CURRENCY_MISMATCH')]").exists())
                .andExpect(jsonPath("$.findings[?(@.ruleCode == 'LOW_CONFIDENCE_MATCH')]").exists())
                .andReturn();
        JsonNode body = body(result);
        long runId = body.path("run").path("id").asLong();
        assertThat(body.path("findings").size()).isEqualTo(body.path("run").path("deterministicFindings").asInt());

        mvc.perform(get("/api/audit/runs").session(reviewer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(runId));
        mvc.perform(get("/api/audit/runs/" + runId).session(reviewer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.run.id").value(runId))
                .andExpect(jsonPath("$.findings.length()").value(body.path("findings").size()));
        mvc.perform(get("/api/audit/findings?status=OPEN&runId=" + runId).session(reviewer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(body.path("findings").size()))
                .andExpect(jsonPath("$.content[0].severity").value("CRITICAL"));
    }

    @Test
    void ai_is_disabled_by_default_even_when_requested() throws Exception {
        seedMatch();
        MockHttpSession admin = login("boss", Role.ADMIN);
        mvc.perform(post("/api/audit/runs").session(admin)
                        .header("X-Requested-With", "XMLHttpRequest")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"useAi\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.run.aiStatus").value("DISABLED"))
                .andExpect(jsonPath("$.run.aiMessage").value(org.hamcrest.Matchers.containsString("switched off")));
        mvc.perform(post("/api/audit/runs").session(admin)
                        .header("X-Requested-With", "XMLHttpRequest")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"useAi\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.run.aiStatus").value("SKIPPED"));
    }

    @Test
    void state_changing_audit_calls_require_the_ajax_header() throws Exception {
        seedMatch();
        MockHttpSession reviewer = login("rita", Role.REVIEWER);
        mvc.perform(post("/api/audit/runs").session(reviewer)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM match_audit_run", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM match_audit_finding", Integer.class)).isZero();
    }

    @Test
    void run_request_is_strict_about_unknown_fields_and_types() throws Exception {
        seedMatch();
        MockHttpSession reviewer = login("rita", Role.REVIEWER);
        mvc.perform(post("/api/audit/runs").session(reviewer).header("X-Requested-With", "XMLHttpRequest")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"useAi\":\"yes\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/audit/runs").session(reviewer).header("X-Requested-With", "XMLHttpRequest")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"whatever\":true}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/audit/runs").session(reviewer).header("X-Requested-With", "XMLHttpRequest")
                        .contentType(MediaType.APPLICATION_JSON).content("[true]"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/audit/findings?status=NOPE").session(reviewer)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/audit/history?event=NOPE").session(reviewer)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/audit/history/999999").session(reviewer)).andExpect(status().isNotFound());
        mvc.perform(get("/api/audit/runs/999999").session(reviewer)).andExpect(status().isNotFound());
    }

    @Test
    void findings_can_be_acknowledged_and_dismissed_through_the_api() throws Exception {
        seedMatch();
        MockHttpSession reviewer = login("rita", Role.REVIEWER);
        MvcResult run = mvc.perform(post("/api/audit/runs").session(reviewer)
                        .header("X-Requested-With", "XMLHttpRequest")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk()).andReturn();
        JsonNode findings = body(run).path("findings");
        long first = findings.get(0).path("id").asLong();
        long second = findings.get(1).path("id").asLong();

        mvc.perform(post("/api/audit/findings/" + first + "/acknowledge").session(reviewer)
                        .header("X-Requested-With", "XMLHttpRequest")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"looked at it\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACKNOWLEDGED"))
                .andExpect(jsonPath("$.resolvedBy").value("rita"))
                .andExpect(jsonPath("$.resolutionNote").value("looked at it"))
                .andExpect(jsonPath("$.resolvedAt").isNotEmpty());
        mvc.perform(post("/api/audit/findings/" + first + "/dismiss").session(reviewer)
                        .header("X-Requested-With", "XMLHttpRequest")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALREADY_RESOLVED"));
        mvc.perform(post("/api/audit/findings/" + second + "/dismiss").session(reviewer)
                        .header("X-Requested-With", "XMLHttpRequest")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DISMISSED"));
        mvc.perform(post("/api/audit/findings/" + second + "/acknowledge").session(reviewer)
                        .header("X-Requested-With", "XMLHttpRequest")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"note\":5}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/audit/findings/999999/acknowledge").session(reviewer)
                        .header("X-Requested-With", "XMLHttpRequest")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isNotFound());
        assertThat(auditDetails("AUDIT_FINDING_ACKNOWLEDGED")).hasSize(1);
        assertThat(auditDetails("AUDIT_FINDING_DISMISSED")).hasSize(1);
    }
}
