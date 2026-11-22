package com.openreconcile.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.openreconcile.matching.MatchCase;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MatchAuditServiceTest extends AuditTestBase {

    private void seedAnomaly() {
        long customer = customer("Acme Traders");
        long invoice = invoice(customer, "INV-1", "100.0000", "USD");
        long payment = payment("100.0000", "INR", "Wrong Person");
        propose(payment, invoice, "100.0000", MatchCase.EXACT, "0", 0.50);
    }

    @Test
    void a_clean_approved_match_has_no_findings() {
        cleanApprovedMatch();
        AuditRunResult result = audit.run("alice", false);
        assertThat(result.run().recordsScanned()).isEqualTo(1);
        assertThat(result.run().deterministicFindings()).isZero();
        assertThat(result.run().aiFindings()).isZero();
        assertThat(result.run().aiStatus()).isEqualTo("SKIPPED");
        assertThat(result.run().aiMessage()).contains("not requested");
        assertThat(result.findings()).isEmpty();
        assertThat(result.findings()).isEmpty();
        assertThat(result.run().finishedAt()).isNotNull();
    }

    @Test
    void deterministic_rules_find_anomalies_without_any_ai() {
        seedAnomaly();
        AuditRunResult result = audit.run("alice", false);
        assertThat(result.run().recordsScanned()).isEqualTo(1);
        assertThat(result.findings()).extracting(FindingView::source).containsOnly("DETERMINISTIC");
        assertThat(result.findings()).extracting(FindingView::ruleCode)
                .contains("CURRENCY_MISMATCH", "PAYER_NAME_MISMATCH", "LOW_CONFIDENCE_MATCH");
        assertThat(result.findings()).anySatisfy(f -> {
            assertThat(f.ruleCode()).isEqualTo("CURRENCY_MISMATCH");
            assertThat(f.severity()).isEqualTo("CRITICAL");
            assertThat(f.evidence().path("paymentCurrency").asText()).isEqualTo("INR");
            assertThat(f.evidence().path("invoiceCurrency").asText()).isEqualTo("USD");
        });
        assertThat(result.run().deterministicFindings()).isEqualTo(result.findings().size());
        assertThat(result.run().aiFindings()).isZero();
        assertThat(result.run().aiStatus()).isEqualTo("SKIPPED");
    }
}
