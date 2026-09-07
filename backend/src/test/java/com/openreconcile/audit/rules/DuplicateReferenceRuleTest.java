package com.openreconcile.audit.rules;

import static com.openreconcile.audit.rules.RuleTestSupport.evaluate;
import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.TestSnapshots;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class DuplicateReferenceRuleTest {
    private final DuplicateReferenceRule rule = new DuplicateReferenceRule();

    private static com.openreconcile.audit.MatchSnapshot match(long historyId, long proposalId, long paymentId,
                                                               String amount, String utr, String reference, String cheque) {
        return TestSnapshots.match().historyId(historyId).proposalId(proposalId)
                .payment(paymentId, amount, "USD", "2025-01-15", "Acme Traders", "APPROVED", false, true, false,
                        Set.of(), utr, reference, cheque)
                .invoice(10, "INV-" + historyId, "Acme Traders", amount, "USD", "2025-01-01", "2025-01-20", "0.0000")
                .allocation(paymentId, 10, amount, "CONFIRMED").build();
    }

    @Test
    void shared_utr_is_a_warning_on_the_later_match() {
        List<FindingDraft> out = evaluate(rule, match(1, 1, 1, "100.0000", "UTR123", null, null),
                match(2, 2, 2, "100.0000", "utr123", null, null));
        assertThat(out).singleElement().satisfies(f -> {
            assertThat(f.severity()).isEqualTo(AuditSeverity.WARNING);
            assertThat(f.paymentId()).isEqualTo(2L);
            assertThat(f.detail()).contains("utr");
        });
    }

    @Test
    void shared_reference_is_reported() {
        assertThat(evaluate(rule, match(1, 1, 1, "500.0000", null, "REF-9", null),
                match(2, 2, 2, "700.0000", null, "REF-9", null))).hasSize(1);
    }

    @Test
    void same_cheque_number_with_different_amounts_is_not_a_duplicate() {
        assertThat(evaluate(rule, match(1, 1, 1, "100.0000", null, null, "5521"),
                match(2, 2, 2, "200.0000", null, null, "5521"))).isEmpty();
    }

    @Test
    void different_references_are_clean() {
        assertThat(evaluate(rule, match(1, 1, 1, "100.0000", "UTR1", null, null),
                match(2, 2, 2, "100.0000", "UTR2", null, null))).isEmpty();
    }
}
