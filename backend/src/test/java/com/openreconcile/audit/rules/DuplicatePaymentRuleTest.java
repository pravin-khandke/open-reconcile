package com.openreconcile.audit.rules;

import static com.openreconcile.audit.rules.RuleTestSupport.evaluate;
import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.MatchSnapshot;
import com.openreconcile.audit.TestSnapshots;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class DuplicatePaymentRuleTest {
    private final DuplicatePaymentRule rule = new DuplicatePaymentRule();

    private static MatchSnapshot match(long historyId, long proposalId, long paymentId, String amount, String payer,
                                       String utr, String reference) {
        return TestSnapshots.match().historyId(historyId).proposalId(proposalId)
                .payment(paymentId, amount, "USD", "2025-01-15", payer, "APPROVED", false, true, false,
                        Set.of(), utr, reference, null)
                .invoice(10, "INV-" + historyId, "Acme Traders", amount, "USD", "2025-01-01", "2025-01-20", "0.0000")
                .allocation(paymentId, 10, amount, "CONFIRMED").build();
    }

    @Test
    void same_payer_amount_and_date_with_no_reference_is_a_warning() {
        List<FindingDraft> out = evaluate(rule, match(1, 1, 1, "250.0000", "Acme Traders", null, null),
                match(2, 2, 2, "250.0000", "ACME TRADERS", null, null));
        assertThat(out).singleElement().extracting(FindingDraft::severity).isEqualTo(AuditSeverity.WARNING);
    }

    @Test
    void different_amounts_are_clean() {
        assertThat(evaluate(rule, match(1, 1, 1, "250.0000", "Acme Traders", null, null),
                match(2, 2, 2, "251.0000", "Acme Traders", null, null))).isEmpty();
    }

    @Test
    void different_payers_are_clean() {
        assertThat(evaluate(rule, match(1, 1, 1, "250.0000", "Acme Traders", null, null),
                match(2, 2, 2, "250.0000", "Beta Corp", null, null))).isEmpty();
    }

    @Test
    void payments_with_references_are_left_to_the_reference_rule() {
        assertThat(evaluate(rule, match(1, 1, 1, "250.0000", "Acme Traders", "UTR1", null),
                match(2, 2, 2, "250.0000", "Acme Traders", "UTR2", null))).isEmpty();
    }
}
