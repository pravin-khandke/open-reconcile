package com.openreconcile.audit.ai;

import static com.openreconcile.audit.TestSnapshots.cleanApproved;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.openreconcile.ai.AiAvailability;
import com.openreconcile.ai.AiCallException;
import com.openreconcile.ai.SpringAiGateway;
import com.openreconcile.audit.FindingDraft;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class SpringAiMatchAuditorTest {
    @Test
    void sends_the_summary_to_the_model_and_returns_validated_findings() {
        AiAvailability availability = mock(AiAvailability.class);
        SpringAiGateway gateway = mock(SpringAiGateway.class);
        when(availability.unavailableReason()).thenReturn(null);
        when(gateway.completeText(eq(AiAuditPrompt.SYSTEM), anyString()))
                .thenReturn("{\"findings\":[{\"ruleCode\":\"ODD\",\"proposalId\":1,\"title\":\"Odd match\","
                        + "\"detail\":\"amount looks odd\"}]}");
        SpringAiMatchAuditor auditor = new SpringAiMatchAuditor(availability, gateway);

        List<FindingDraft> out = auditor.audit(List.of(cleanApproved()));

        assertThat(out).singleElement().satisfies(f -> {
            assertThat(f.ruleCode()).isEqualTo("AI_ODD");
            assertThat(f.proposalId()).isEqualTo(1L);
        });
        ArgumentCaptor<String> user = ArgumentCaptor.forClass(String.class);
        verify(gateway).completeText(eq(AiAuditPrompt.SYSTEM), user.capture());
        assertThat(user.getValue()).startsWith("Audit these matches:").contains("\"proposalId\":1")
                .contains("\"amount\":\"100.0000\"");
    }

    @Test
    void unavailable_auditor_throws_without_calling_the_model() {
        AiAvailability availability = mock(AiAvailability.class);
        SpringAiGateway gateway = mock(SpringAiGateway.class);
        when(availability.unavailableReason()).thenReturn("the AI model is not configured (set AI_API_KEY)");
        SpringAiMatchAuditor auditor = new SpringAiMatchAuditor(availability, gateway);
        assertThatThrownBy(() -> auditor.audit(List.of(cleanApproved())))
                .isInstanceOf(AiCallException.class).hasMessageContaining("AI_API_KEY");
        verify(gateway, never()).completeText(anyString(), anyString());
    }

    @Test
    void no_matches_means_no_model_call() {
        AiAvailability availability = mock(AiAvailability.class);
        SpringAiGateway gateway = mock(SpringAiGateway.class);
        when(availability.unavailableReason()).thenReturn(null);
        SpringAiMatchAuditor auditor = new SpringAiMatchAuditor(availability, gateway);
        assertThat(auditor.audit(List.of())).isEmpty();
        verify(gateway, never()).completeText(anyString(), anyString());
    }
}
