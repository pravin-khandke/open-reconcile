package com.openreconcile.audit.rules;

import static com.openreconcile.audit.TestSnapshots.cleanApproved;
import static com.openreconcile.audit.rules.RuleTestSupport.evaluate;
import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.TestSnapshots;
import java.util.List;
import org.junit.jupiter.api.Test;

class MissingAllocationRuleTest {
    private final MissingAllocationRule rule = new MissingAllocationRule();

    @Test
    void payment_without_allocations_is_critical() {
        List<FindingDraft> out = evaluate(rule, TestSnapshots.from(cleanApproved()).noAllocations().build());
        assertThat(out).singleElement().extracting(FindingDraft::severity).isEqualTo(AuditSeverity.CRITICAL);
    }

    @Test
    void payment_with_an_allocation_is_clean() {
        assertThat(evaluate(rule, cleanApproved())).isEmpty();
    }

    @Test
    void only_the_payment_without_allocation_is_named() {
        List<FindingDraft> out = evaluate(rule, TestSnapshots.match().event("MULTI_PAYMENT")
                .payment(1, "50.0000", "USD", "2025-01-15", "Acme Traders")
                .payment(2, "50.0000", "USD", "2025-01-15", "Acme Traders")
                .invoice(10, "INV-1", "Acme Traders", "50.0000", "USD", "2025-01-01", "2025-01-20", "0.0000")
                .allocation(1, 10, "50.0000", "CONFIRMED").build());
        assertThat(out).singleElement().extracting(FindingDraft::paymentId).isEqualTo(2L);
    }
}
