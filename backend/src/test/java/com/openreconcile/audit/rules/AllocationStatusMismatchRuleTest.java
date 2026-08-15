package com.openreconcile.audit.rules;

import static com.openreconcile.audit.TestSnapshots.cleanApproved;
import static com.openreconcile.audit.rules.RuleTestSupport.evaluate;
import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.TestSnapshots;
import java.util.List;
import org.junit.jupiter.api.Test;

class AllocationStatusMismatchRuleTest {
    private final AllocationStatusMismatchRule rule = new AllocationStatusMismatchRule();

    @Test
    void approved_with_confirmed_allocations_is_clean() {
        assertThat(evaluate(rule, cleanApproved())).isEmpty();
    }

    @Test
    void approved_with_proposed_allocation_is_critical() {
        List<FindingDraft> out = evaluate(rule, TestSnapshots.from(cleanApproved())
                .allocation(1, 10, "100.0000", "PROPOSED").build());
        assertThat(out).anySatisfy(f -> assertThat(f.severity()).isEqualTo(AuditSeverity.CRITICAL));
        // the original confirmed allocation plus the added proposed one: one mismatch
        assertThat(out).filteredOn(f -> "PROPOSED".equals(f.evidence().get("actual"))).hasSize(1);
    }

    @Test
    void proposed_with_confirmed_allocation_is_a_warning() {
        List<FindingDraft> out = evaluate(rule, TestSnapshots.from(TestSnapshots.cleanProposed())
                .allocation(1, 10, "100.0000", "CONFIRMED").build());
        assertThat(out).anySatisfy(f -> {
            assertThat(f.severity()).isEqualTo(AuditSeverity.WARNING);
            assertThat(f.evidence().get("actual")).isEqualTo("CONFIRMED");
        });
    }
}
