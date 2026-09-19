package com.openreconcile.audit.rules;

import static com.openreconcile.audit.TestSnapshots.cleanApproved;
import static com.openreconcile.audit.rules.RuleTestSupport.evaluate;
import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.TestSnapshots;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ManualEntryMatchedRuleTest {
    private final ManualEntryMatchedRule rule = new ManualEntryMatchedRule();

    @Test
    void normal_payment_is_clean() {
        assertThat(evaluate(rule, cleanApproved())).isEmpty();
    }

    @Test
    void payment_needing_manual_entry_is_critical() {
        List<FindingDraft> out = evaluate(rule, TestSnapshots.match().event("PROPOSED")
                .payment(1, "0.0000", "USD", "2025-01-15", null, "PROPOSED", false, true, true,
                        Set.of("amount"), null, null, null)
                .invoice(10, "INV-1", "Acme Traders", "100.0000", "USD", "2025-01-01", "2025-01-20", "100.0000")
                .allocation(1, 10, "100.0000", "PROPOSED").build());
        assertThat(out).singleElement().satisfies(f -> {
            assertThat(f.severity()).isEqualTo(AuditSeverity.CRITICAL);
            assertThat(f.ruleCode()).isEqualTo("MANUAL_ENTRY_MATCHED");
        });
    }
}
