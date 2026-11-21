package com.openreconcile.audit.ai;

import static com.openreconcile.audit.TestSnapshots.cleanApproved;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.openreconcile.ai.AiCallException;
import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.AuditSource;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.MatchSnapshot;
import java.util.List;
import org.junit.jupiter.api.Test;

class AiAuditParserTest {
    private final MatchSnapshot clean = cleanApproved();

    @Test
    void parses_a_valid_finding_and_links_it_to_the_snapshot() {
        String answer = """
                {"findings":[{"ruleCode":"wrong_customer","severity":"CRITICAL","proposalId":1,"paymentId":1,
                  "invoiceId":10,"title":"Likely wrong customer","detail":"payer and customer do not match",
                  "confidence":0.82}]}
                """;
        List<FindingDraft> out = AiAuditParser.parse(answer, List.of(clean));
        assertThat(out).singleElement().satisfies(f -> {
            assertThat(f.source()).isEqualTo(AuditSource.AI);
            assertThat(f.ruleCode()).isEqualTo("AI_WRONG_CUSTOMER");
            assertThat(f.severity()).isEqualTo(AuditSeverity.CRITICAL);
            assertThat(f.historyId()).isEqualTo(1L);
            assertThat(f.proposalId()).isEqualTo(1L);
            assertThat(f.paymentId()).isEqualTo(1L);
            assertThat(f.invoiceId()).isEqualTo(10L);
            assertThat(f.title()).isEqualTo("Likely wrong customer");
            assertThat(f.evidence()).containsEntry("aiConfidence", 0.82).containsEntry("aiRuleCode", "wrong_customer");
        });
    }

    @Test
    void keeps_an_existing_ai_prefix() {
        List<FindingDraft> out = AiAuditParser.parse(
                "{\"findings\":[{\"ruleCode\":\"AI_DUPLICATE\",\"proposalId\":1,\"detail\":\"same payment twice\"}]}",
                List.of(clean));
        assertThat(out).singleElement().extracting(FindingDraft::ruleCode).isEqualTo("AI_DUPLICATE");
    }

    @Test
    void drops_a_finding_for_a_proposal_that_was_not_shown() {
        String answer = "{\"findings\":[{\"ruleCode\":\"HALLUCINATION\",\"proposalId\":999,\"paymentId\":1,"
                + "\"detail\":\"made up\"}]}";
        assertThat(AiAuditParser.parse(answer, List.of(clean))).isEmpty();
    }

    @Test
    void drops_a_finding_whose_payment_is_not_in_the_named_proposal() {
        String answer = "{\"findings\":[{\"ruleCode\":\"X\",\"proposalId\":1,\"paymentId\":77,\"detail\":\"bad\"}]}";
        assertThat(AiAuditParser.parse(answer, List.of(clean))).isEmpty();
    }

    @Test
    void resolves_by_payment_id_when_no_proposal_is_given() {
        List<FindingDraft> out = AiAuditParser.parse(
                "{\"findings\":[{\"ruleCode\":\"X\",\"paymentId\":1,\"detail\":\"suspicious\"}]}", List.of(clean));
        assertThat(out).singleElement().satisfies(f -> {
            assertThat(f.proposalId()).isEqualTo(1L);
            assertThat(f.paymentId()).isEqualTo(1L);
        });
    }

    @Test
    void an_invoice_not_in_the_snapshot_is_dropped_but_the_finding_is_kept() {
        List<FindingDraft> out = AiAuditParser.parse(
                "{\"findings\":[{\"ruleCode\":\"X\",\"proposalId\":1,\"invoiceId\":55,\"detail\":\"bad\"}]}",
                List.of(clean));
        assertThat(out).singleElement().satisfies(f -> assertThat(f.invoiceId()).isNull());
    }

    @Test
    void unknown_severity_falls_back_to_warning() {
        List<FindingDraft> out = AiAuditParser.parse(
                "{\"findings\":[{\"ruleCode\":\"X\",\"proposalId\":1,\"severity\":\"panic\",\"detail\":\"bad\"}]}",
                List.of(clean));
        assertThat(out).singleElement().extracting(FindingDraft::severity).isEqualTo(AuditSeverity.WARNING);
    }

    @Test
    void duplicate_findings_are_removed() {
        String answer = "{\"findings\":["
                + "{\"ruleCode\":\"X\",\"proposalId\":1,\"title\":\"Same\",\"detail\":\"one\"},"
                + "{\"ruleCode\":\"X\",\"proposalId\":1,\"title\":\"Same\",\"detail\":\"two\"}]}";
        assertThat(AiAuditParser.parse(answer, List.of(clean))).hasSize(1);
    }

    @Test
    void at_most_twenty_findings_are_kept() {
        StringBuilder sb = new StringBuilder("{\"findings\":[");
        for (int i = 0; i < 25; i++) {
            if (i > 0) sb.append(',');
            sb.append("{\"ruleCode\":\"R").append(i).append("\",\"proposalId\":1,\"title\":\"Case ").append(i)
                    .append("\",\"detail\":\"detail ").append(i).append("\"}");
        }
        sb.append("]}");
        assertThat(AiAuditParser.parse(sb.toString(), List.of(clean))).hasSize(20);
    }

    @Test
    void long_text_is_capped() {
        String answer = "{\"findings\":[{\"ruleCode\":\"X\",\"proposalId\":1,\"title\":\"" + "t".repeat(400)
                + "\",\"detail\":\"" + "d".repeat(2500) + "\"}]}";
        FindingDraft f = AiAuditParser.parse(answer, List.of(clean)).get(0);
        assertThat(f.title()).hasSize(255);
        assertThat(f.detail()).hasSize(2000);
    }

    @Test
    void markdown_fences_around_the_object_are_tolerated() {
        String answer = "```json\n{\"findings\":[{\"ruleCode\":\"X\",\"proposalId\":1,\"detail\":\"bad\"}]}\n```";
        assertThat(AiAuditParser.parse(answer, List.of(clean))).hasSize(1);
    }

    @Test
    void empty_findings_are_valid() {
        assertThat(AiAuditParser.parse("{\"findings\":[]}", List.of(clean))).isEmpty();
    }

    @Test
    void an_answer_without_an_object_or_findings_list_is_refused() {
        assertThatThrownBy(() -> AiAuditParser.parse("no json", List.of(clean))).isInstanceOf(AiCallException.class);
        assertThatThrownBy(() -> AiAuditParser.parse("{\"result\":\"ok\"}", List.of(clean)))
                .isInstanceOf(AiCallException.class).hasMessageContaining("no findings list");
        assertThatThrownBy(() -> AiAuditParser.parse("{\"findings\": [oops}", List.of(clean)))
                .isInstanceOf(AiCallException.class).hasMessageContaining("not valid JSON");
        assertThatThrownBy(() -> AiAuditParser.parse(null, List.of(clean))).isInstanceOf(AiCallException.class);
    }
}
