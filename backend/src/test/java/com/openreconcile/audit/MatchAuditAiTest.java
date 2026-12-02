package com.openreconcile.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.openreconcile.admin.SettingKey;
import com.openreconcile.ai.AiAvailability;
import com.openreconcile.ai.AiCallException;
import com.openreconcile.audit.ai.AiMatchAuditor;
import com.openreconcile.matching.MatchCase;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

class MatchAuditAiTest extends AuditTestBase {
    @MockitoBean AiMatchAuditor aiAuditor;
    @MockitoBean AiAvailability aiAvailability;

    @Test
    void ai_off_in_settings_is_disabled_and_never_calls_the_model() {
        cleanApprovedMatch();
        AuditRunResult result = audit.run("alice", true);
        assertThat(result.run().aiStatus()).isEqualTo("DISABLED");
        assertThat(result.run().aiMessage()).contains("switched off");
        assertThat(result.run().aiModel()).isNull();
        verifyNoInteractions(aiAuditor, aiAvailability);
    }

    @Test
    void without_an_api_key_the_ai_audit_is_unavailable() {
        cleanApprovedMatch();
        settings.apply(Map.of(SettingKey.AI_AUDIT_ENABLED.name(), "true"), "test");
        when(aiAvailability.unavailableReason()).thenReturn("the AI model is not configured (set AI_API_KEY)");
        AuditRunResult result = audit.run("alice", true);
        assertThat(result.run().aiStatus()).isEqualTo("UNAVAILABLE");
        assertThat(result.run().aiMessage()).contains("AI_API_KEY");
        assertThat(result.run().aiModel()).isNull();
        verifyNoInteractions(aiAuditor);
    }

    @Test
    void when_enabled_the_ai_auditor_runs_and_its_findings_are_stored_as_ai() {
        cleanApprovedMatch();
        settings.apply(Map.of(SettingKey.AI_AUDIT_ENABLED.name(), "true"), "test");
        when(aiAvailability.unavailableReason()).thenReturn(null);
        when(aiAvailability.model()).thenReturn("test-model");
        when(aiAuditor.audit(anyList())).thenAnswer(inv -> {
            List<MatchSnapshot> records = inv.getArgument(0);
            MatchSnapshot m = records.get(0);
            return List.of(FindingDraft.ai("AI_ODD_MATCH", AuditSeverity.CRITICAL, m, 1L, 10L,
                    "Odd match", "the model thinks this is odd", Map.of("aiConfidence", 0.77)));
        });

        AuditRunResult result = audit.run("alice", true);

        assertThat(result.run().aiStatus()).isEqualTo("DONE");
        assertThat(result.run().aiModel()).isEqualTo("test-model");
        assertThat(result.run().aiMessage()).contains("1 match record(s) sent to test-model");
        assertThat(result.run().aiFindings()).isEqualTo(1);
        assertThat(result.run().deterministicFindings()).isZero();
        assertThat(result.findings()).singleElement().satisfies(f -> {
            assertThat(f.source()).isEqualTo("AI");
            assertThat(f.ruleCode()).isEqualTo("AI_ODD_MATCH");
            assertThat(f.severity()).isEqualTo("CRITICAL");
            assertThat(f.evidence().path("aiConfidence").asDouble()).isEqualTo(0.77);
        });
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<MatchSnapshot>> sent = ArgumentCaptor.forClass(List.class);
        verify(aiAuditor).audit(sent.capture());
        assertThat(sent.getValue()).hasSize(1);
        assertThat(sent.getValue().get(0).proposalId()).isNotNull();
    }

    @Test
    void ai_record_limit_sends_only_the_latest_matches() {
        for (int i = 0; i < 3; i++) {
            long customer = customer("Acme Traders");
            long invoice = invoice(customer, "INV-" + i, "100.0000", "USD");
            long payment = payment("100.0000", "USD", "Acme Traders");
            proposeExact(payment, invoice, "100.0000");
        }
        settings.apply(Map.of(SettingKey.AI_AUDIT_ENABLED.name(), "true",
                SettingKey.AI_AUDIT_MAX_RECORDS.name(), "2"), "test");
        when(aiAvailability.unavailableReason()).thenReturn(null);
        when(aiAvailability.model()).thenReturn("test-model");
        when(aiAuditor.audit(anyList())).thenReturn(List.of());

        AuditRunResult result = audit.run("alice", true);

        assertThat(result.run().aiStatus()).isEqualTo("DONE");
        assertThat(result.run().aiMessage()).contains("2 match record(s)");
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<MatchSnapshot>> sent = ArgumentCaptor.forClass(List.class);
        verify(aiAuditor).audit(sent.capture());
        assertThat(sent.getValue()).hasSize(2);
        List<Long> latest = jdbc.queryForList("SELECT id FROM match_history ORDER BY id DESC LIMIT 2", Long.class);
        assertThat(sent.getValue()).extracting(MatchSnapshot::historyId).containsExactlyInAnyOrderElementsOf(latest);
    }

    @Test
    void an_ai_failure_is_recorded_on_the_run_and_deterministic_findings_survive() {
        long customer = customer("Acme Traders");
        long invoice = invoice(customer, "INV-1", "100.0000", "USD");
        long payment = payment("100.0000", "USD", "Wrong Person");
        propose(payment, invoice, "100.0000", MatchCase.EXACT, "0", 0.50);
        settings.apply(Map.of(SettingKey.AI_AUDIT_ENABLED.name(), "true"), "test");
        when(aiAvailability.unavailableReason()).thenReturn(null);
        when(aiAvailability.model()).thenReturn("test-model");
        when(aiAuditor.audit(anyList())).thenThrow(new AiCallException("the AI model call failed (TimeoutException)"));

        AuditRunResult result = audit.run("alice", true);

        assertThat(result.run().aiStatus()).isEqualTo("FAILED");
        assertThat(result.run().aiMessage()).contains("model call failed");
        assertThat(result.run().aiFindings()).isZero();
        assertThat(result.run().deterministicFindings()).isPositive();
        assertThat(result.findings()).allSatisfy(f -> assertThat(f.source()).isEqualTo("DETERMINISTIC"));
    }

    @Test
    void explicitly_not_requesting_ai_overrides_the_enabled_setting() {
        cleanApprovedMatch();
        settings.apply(Map.of(SettingKey.AI_AUDIT_ENABLED.name(), "true"), "test");
        AuditRunResult result = audit.run("alice", false);
        assertThat(result.run().aiStatus()).isEqualTo("SKIPPED");
        verify(aiAuditor, never()).audit(anyList());
        verifyNoInteractions(aiAvailability);
    }

    @Test
    void no_active_matches_skips_the_ai_call() {
        settings.apply(Map.of(SettingKey.AI_AUDIT_ENABLED.name(), "true"), "test");
        when(aiAvailability.unavailableReason()).thenReturn(null);
        AuditRunResult result = audit.run("alice", true);
        assertThat(result.run().aiStatus()).isEqualTo("SKIPPED");
        assertThat(result.run().aiMessage()).contains("no active matches");
        verifyNoInteractions(aiAuditor);
    }
}
