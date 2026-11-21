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
}
