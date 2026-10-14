package com.openreconcile.audit.rules;

import static com.openreconcile.audit.rules.RuleTestSupport.evaluate;
import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.TestSnapshots;
import java.util.List;
import org.junit.jupiter.api.Test;

class UnbalancedSplitRuleTest {
    private final UnbalancedSplitRule rule = new UnbalancedSplitRule();

    private static TestSnapshots.Builder split(String difference, boolean warning) {
        return TestSnapshots.match().event("APPROVED").matchCase("SPLIT").difference(difference).warning(warning)
                .payment(1, "100.0000", "USD", "2025-01-15", "Acme Traders")
                .invoice(10, "INV-1", "Acme Traders", "60.0000", "USD", "2025-01-01", "2025-01-20", "0.0000")
                .invoice(11, "INV-2", "Acme Traders", "40.0000", "USD", "2025-01-01", "2025-01-20", "0.0000")
                .allocation(1, 10, "60.0000", "CONFIRMED")
                .allocation(1, 11, "40.0000", "CONFIRMED");
    }

    @Test
    void balanced_split_is_clean() {
        assertThat(evaluate(rule, split("0", false).build())).isEmpty();
    }

    @Test
    void flagged_split_is_a_warning() {
        List<FindingDraft> out = evaluate(rule, split("0", true).build());
        assertThat(out).singleElement().extracting(FindingDraft::severity).isEqualTo(AuditSeverity.WARNING);
    }

    @Test
    void non_zero_difference_is_a_warning() {
        assertThat(evaluate(rule, split("-10.0000", false).build())).hasSize(1);
    }

    @Test
    void non_split_match_is_ignored() {
        assertThat(evaluate(rule, TestSnapshots.cleanApproved())).isEmpty();
    }
}
