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

    @Test
    void findings_are_stored_as_open_and_listed_most_serious_first() {
        seedAnomaly();
        audit.run("alice", false);
        FindingPage page = audit.findings(FindingStatus.OPEN, null, 0, 20);
        assertThat(page.totalElements()).isEqualTo(3);
        assertThat(page.content().get(0).severity()).isEqualTo("CRITICAL");
        assertThat(page.content()).allSatisfy(f -> {
            assertThat(f.status()).isEqualTo("OPEN");
            assertThat(f.timesSeen()).isEqualTo(1);
            assertThat(f.proposalId()).isNotNull();
            assertThat(f.historyId()).isNotNull();
        });
    }

    @Test
    void repeated_runs_update_the_same_findings_instead_of_duplicating() {
        seedAnomaly();
        AuditRunResult first = audit.run("alice", false);
        long firstId = first.findings().get(0).id();
        AuditRunResult second = audit.run("bob", false);
        assertThat(second.findings()).hasSize(first.findings().size());
        FindingView again = second.findings().stream().filter(f -> f.id() == firstId).findFirst().orElseThrow();
        assertThat(again.timesSeen()).isEqualTo(2);
        assertThat(again.lastSeenAt()).isAfterOrEqualTo(again.createdAt());
        assertThat(audit.findings(FindingStatus.OPEN, null, 0, 20).totalElements()).isEqualTo(first.findings().size());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM match_audit_run", Integer.class)).isEqualTo(2);
        AuditRunPage runs = audit.runs(0, 10);
        assertThat(runs.content()).hasSize(2);
        assertThat(runs.content().get(0).requestedBy()).isEqualTo("bob");
    }

    @Test
    void acknowledging_and_dismissing_findings_is_logged_and_not_repeatable() {
        seedAnomaly();
        AuditRunResult result = audit.run("alice", false);
        long critical = result.findings().get(0).id();
        long other = result.findings().get(1).id();

        FindingView ack = audit.resolve(critical, FindingStatus.ACKNOWLEDGED, "checked the currency", "rita");
        assertThat(ack.status()).isEqualTo("ACKNOWLEDGED");
        assertThat(ack.resolvedBy()).isEqualTo("rita");
        assertThat(ack.resolvedAt()).isNotNull();
        assertThat(ack.resolutionNote()).isEqualTo("checked the currency");
        Map<String, Object> logged = jdbc.queryForMap("SELECT action, entity, entity_id, user_name, detail FROM audit_log"
                + " WHERE action = 'AUDIT_FINDING_ACKNOWLEDGED'");
        assertThat(logged.get("entity")).isEqualTo("audit_finding");
        assertThat(logged.get("entity_id")).isEqualTo(String.valueOf(critical));
        assertThat(logged.get("user_name")).isEqualTo("rita");
        assertThat((String) logged.get("detail")).contains("checked the currency");

        FindingView dismissed = audit.resolve(other, FindingStatus.DISMISSED, null, "rita");
        assertThat(dismissed.status()).isEqualTo("DISMISSED");
        assertThat(dismissed.resolutionNote()).isNull();

        assertThatThrownBy(() -> audit.resolve(critical, FindingStatus.DISMISSED, "again", "rita"))
                .isInstanceOfSatisfying(AuditException.class, e -> {
                    assertThat(e.status().value()).isEqualTo(409);
                    assertThat(e.code()).isEqualTo("ALREADY_RESOLVED");
                });
        assertThat(audit.findings(FindingStatus.ACKNOWLEDGED, null, 0, 20).totalElements()).isEqualTo(1);
        assertThat(audit.findings(FindingStatus.DISMISSED, null, 0, 20).totalElements()).isEqualTo(1);
        assertThat(audit.findings(FindingStatus.OPEN, null, 0, 20).totalElements()).isEqualTo(1);
    }

    @Test
    void resolving_validates_the_finding_the_status_and_the_note() {
        seedAnomaly();
        long id = audit.run("alice", false).findings().get(0).id();
        assertThatThrownBy(() -> audit.resolve(999999, FindingStatus.DISMISSED, null, "rita"))
                .isInstanceOfSatisfying(AuditException.class, e -> assertThat(e.status().value()).isEqualTo(404));
        assertThatThrownBy(() -> audit.resolve(id, FindingStatus.OPEN, null, "rita"))
                .isInstanceOfSatisfying(AuditException.class, e -> assertThat(e.status().value()).isEqualTo(400));
        assertThatThrownBy(() -> audit.resolve(id, FindingStatus.DISMISSED, "bad\u0007note", "rita"))
                .isInstanceOfSatisfying(AuditException.class, e -> assertThat(e.status().value()).isEqualTo(400));
        assertThatThrownBy(() -> audit.resolve(id, FindingStatus.DISMISSED, "x".repeat(501), "rita"))
                .isInstanceOfSatisfying(AuditException.class, e -> assertThat(e.status().value()).isEqualTo(400));
    }

    @Test
    void rules_catalog_lists_every_deterministic_rule() {
        List<RuleInfo> rules = audit.rulesCatalog();
        assertThat(rules).hasSizeGreaterThanOrEqualTo(20);
        assertThat(rules).extracting(RuleInfo::code).contains("AMOUNT_MISMATCH", "CURRENCY_MISMATCH",
                "DUPLICATE_PAYMENT", "INVOICE_OVER_ALLOCATED", "LOW_OCR_CONFIDENCE");
        assertThat(rules).allSatisfy(r -> {
            assertThat(r.code()).matches("[A-Z_]+");
            assertThat(r.title()).isNotBlank();
        });
    }

    @Test
    void a_future_dated_payment_is_flagged_using_the_audit_clock() {
        long customer = customer("Acme Traders");
        long invoice = invoice(customer, "INV-1", "100.0000", "USD");
        long payment = payment("100.0000", "USD", "Acme Traders", DAY.plusDays(1), "UTR-FUTURE", true, false, false);
        proposeExact(payment, invoice, "100.0000");
        audit.setClock(java.time.Clock.fixed(java.time.Instant.parse("2025-01-15T12:00:00Z"), java.time.ZoneOffset.UTC));
        try {
            AuditRunResult result = audit.run("alice", false);
            assertThat(result.findings()).anySatisfy(f -> assertThat(f.ruleCode()).isEqualTo("PAYMENT_FUTURE_DATED"));
        } finally {
            audit.setClock(java.time.Clock.systemUTC());
        }
    }

    @Test
    void run_result_can_be_read_back() {
        seedAnomaly();
        AuditRunResult result = audit.run("alice", false);
        AuditRunResult loaded = audit.runResult(result.run().id());
        assertThat(loaded.run().id()).isEqualTo(result.run().id());
        assertThat(loaded.findings()).hasSize(result.findings().size());
        assertThatThrownBy(() -> audit.runResult(999999))
                .isInstanceOfSatisfying(AuditException.class, e -> assertThat(e.status().value()).isEqualTo(404));
    }

    @Test
    void active_scan_ignores_unlinked_expired_and_unmatched_records() {
        long[] ids = cleanApprovedMatch();
        long payment = ids[0];
        review.reopen(payment, version(payment), "rita");
        review.unmatched(payment, new com.openreconcile.review.ReviewModels.UnmatchedRequest(version(payment), "wrong"), "rita");
        assertThat(audit.run("alice", false).run().recordsScanned()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(DISTINCT event) FROM match_history WHERE proposal_id = ?",
                Integer.class, ids[2])).isGreaterThanOrEqualTo(4);
    }

    @Test
    void settings_thresholds_change_the_rules_for_new_snapshots() {
        long customer = customer("Acme Traders");
        long invoice = invoice(customer, "INV-1", "100.0000", "USD");
        long payment = payment("100.0000", "USD", "Acme Traders");
        settings.apply(Map.of("CONFIDENCE_LOW", "0.40"), "test");
        propose(payment, invoice, "100.0000", MatchCase.EXACT, "0", 0.50);
        assertThat(audit.run("alice", false).findings()).extracting(FindingView::ruleCode)
                .doesNotContain("LOW_CONFIDENCE_MATCH");
    }
}
