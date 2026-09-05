package com.openreconcile.audit.rules;

import static com.openreconcile.audit.rules.RuleTestSupport.evaluate;
import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.MatchSnapshot;
import com.openreconcile.audit.TestSnapshots;
import java.util.List;
import org.junit.jupiter.api.Test;

class DuplicatePaymentMatchRuleTest {
    private final DuplicatePaymentMatchRule rule = new DuplicatePaymentMatchRule();

    private static MatchSnapshot match(long historyId, long proposalId, long paymentId) {
        return TestSnapshots.match().historyId(historyId).proposalId(proposalId)
                .payment(paymentId, "100.0000", "USD", "2025-01-15", "Acme Traders")
                .invoice(10, "INV-" + historyId, "Acme Traders", "100.0000", "USD", "2025-01-01", "2025-01-20", "0.0000")
                .allocation(paymentId, 10, "100.0000", "CONFIRMED").build();
    }

    @Test
    void same_payment_in_two_proposals_is_critical() {
        List<FindingDraft> out = evaluate(rule, match(1, 1, 7), match(2, 2, 7));
        assertThat(out).hasSize(2);
        assertThat(out).allSatisfy(f -> assertThat(f.severity()).isEqualTo(AuditSeverity.CRITICAL));
    }

    @Test
    void different_payments_are_clean() {
        assertThat(evaluate(rule, match(1, 1, 7), match(2, 2, 8))).isEmpty();
    }

    @Test
    void payment_in_a_single_proposal_is_clean() {
        assertThat(evaluate(rule, match(1, 1, 7))).isEmpty();
    }
}
