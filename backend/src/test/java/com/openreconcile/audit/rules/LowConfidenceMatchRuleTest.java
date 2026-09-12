package com.openreconcile.audit.rules;

import static com.openreconcile.audit.TestSnapshots.cleanApproved;
import static com.openreconcile.audit.rules.RuleTestSupport.evaluate;
import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.TestSnapshots;
import java.util.List;
import org.junit.jupiter.api.Test;

class LowConfidenceMatchRuleTest {
    private final LowConfidenceMatchRule rule = new LowConfidenceMatchRule();

    @Test
    void high_confidence_is_clean() {
        assertThat(evaluate(rule, cleanApproved())).isEmpty();
    }

    @Test
    void below_the_low_threshold_is_a_warning() {
        List<FindingDraft> out = evaluate(rule, TestSnapshots.from(cleanApproved()).confidence("0.59").build());
        assertThat(out).singleElement().extracting(FindingDraft::severity).isEqualTo(AuditSeverity.WARNING);
    }

    @Test
    void equal_to_the_threshold_is_not_flagged() {
        assertThat(evaluate(rule, TestSnapshots.from(cleanApproved()).confidence("0.60").build())).isEmpty();
    }

    @Test
    void missing_confidence_is_treated_as_zero() {
        List<FindingDraft> out = evaluate(rule, TestSnapshots.from(cleanApproved()).confidence(null).build());
        assertThat(out).hasSize(1);
    }
}
