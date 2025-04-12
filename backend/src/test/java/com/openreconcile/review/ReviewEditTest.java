package com.openreconcile.review;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openreconcile.matching.MatchCase;
import java.util.List;
import org.junit.jupiter.api.Test;

class ReviewEditTest extends ReviewTestBase {
    private final ObjectMapper json = new ObjectMapper();

    private static ReviewModels.EditRequest payer(Long version, String payer) {
        return new ReviewModels.EditRequest(version, payer, null, null, null, null, null, null, null, null);
    }

    @Test
    void edit_payer_is_audited() throws Exception {
        long p = payment("100.00", "INR", "Acme Traders");
        PaymentDetail d = review.edit(p, payer(version(p), "  Acme Traders Pvt Ltd "), "rev");

        assertThat(d.payer()).isEqualTo("Acme Traders Pvt Ltd");
        assertThat(d.version()).isEqualTo(1L);
        String detail = jdbc.queryForObject("SELECT detail FROM audit_log WHERE action = 'REVIEW_EDIT' AND entity = 'payment'"
                + " AND entity_id = ? AND user_name = 'rev'", String.class, String.valueOf(p));
        JsonNode n = json.readTree(detail);
        assertThat(n.at("/payer/old").asText()).isEqualTo("Acme Traders");
        assertThat(n.at("/payer/new").asText()).isEqualTo("Acme Traders Pvt Ltd");
        assertThat(n.has("amount")).isFalse();
        assertThat(n.has("utr")).isFalse();
    }

    @Test
    void an_edit_that_changes_nothing_writes_no_audit_row_and_keeps_the_version() {
        long p = payment("100.00", "INR", "Acme");
        PaymentDetail d = review.edit(p, payer(version(p), "Acme"), "rev");
        assertThat(d.version()).isZero();
        assertThat(count("SELECT count(*) FROM audit_log WHERE action = 'REVIEW_EDIT'")).isZero();
    }

    @Test
    void all_editable_fields_change_and_the_currency_is_upper_cased() {
        long p = payment("100.00", "INR", "Acme");
        PaymentDetail d = review.edit(p, new ReviewModels.EditRequest(0L, "Beta", "1,25,000.50", "usd", "2025-02-01",
                "000123", "UTR9", "REF-1", "memo line", "CREDIT"), "rev");
        assertThat(d.amount()).isEqualByComparingTo("125000.50");
        assertThat(d.currency()).isEqualTo("USD");
        assertThat(d.date().toString()).isEqualTo("2025-02-01");
        assertThat(d.chequeNo()).isEqualTo("000123");
        assertThat(d.utr()).isEqualTo("UTR9");
        assertThat(d.reference()).isEqualTo("REF-1");
        assertThat(d.narration()).isEqualTo("memo line");
        assertThat(d.status()).isEqualTo("NEW");
    }

    @Test
    void bad_values_are_rejected_and_nothing_changes() {
        long p = payment("100.00", "INR", "Acme");
        List<ReviewModels.EditRequest> bad = List.of(
                new ReviewModels.EditRequest(0L, null, "0", null, null, null, null, null, null, null),
                new ReviewModels.EditRequest(0L, null, "-5", null, null, null, null, null, null, null),
                new ReviewModels.EditRequest(0L, null, "12.34567", null, null, null, null, null, null, null),
                new ReviewModels.EditRequest(0L, null, "ten", null, null, null, null, null, null, null),
                new ReviewModels.EditRequest(0L, null, "1" + "0".repeat(16), null, null, null, null, null, null, null),
                new ReviewModels.EditRequest(0L, null, null, "EUR", null, null, null, null, null, null),
                new ReviewModels.EditRequest(0L, null, null, "rupee", null, null, null, null, null, null),
                new ReviewModels.EditRequest(0L, null, null, null, "2025-02-30", null, null, null, null, null),
                new ReviewModels.EditRequest(0L, null, null, null, "01/02/2025", null, null, null, null, null),
                new ReviewModels.EditRequest(0L, "a\u0000b", null, null, null, null, null, null, null, null),
                new ReviewModels.EditRequest(0L, null, null, null, null, null, null, null, "line\nbreak", null),
                new ReviewModels.EditRequest(0L, "x".repeat(256), null, null, null, null, null, null, null, null),
                new ReviewModels.EditRequest(0L, null, null, null, null, "c".repeat(33), null, null, null, null),
                new ReviewModels.EditRequest(0L, null, null, null, null, null, "u".repeat(65), null, null, null),
                new ReviewModels.EditRequest(0L, null, null, null, null, null, null, "r".repeat(256), null, null),
                new ReviewModels.EditRequest(0L, null, null, null, null, null, null, null, "n".repeat(1001), null),
                new ReviewModels.EditRequest(0L, null, null, null, null, null, null, null, null, "UNKNOWN"),
                new ReviewModels.EditRequest(0L, null, null, null, null, null, null, null, null, "sideways"));
        for (ReviewModels.EditRequest r : bad) {
            assertThat(refused(() -> review.edit(p, r, "rev")).status()).as(r.toString()).isEqualTo(400);
        }
        assertThat(version(p)).isZero();
        assertThat(count("SELECT count(*) FROM audit_log WHERE action = 'REVIEW_EDIT'")).isZero();
    }

    @Test
    void a_disabled_currency_is_refused_until_an_admin_enables_it() {
        long p = payment("100.00", "INR", "Acme");
        ReviewModels.EditRequest r = new ReviewModels.EditRequest(0L, null, null, "EUR", null, null, null, null, null, null);
        assertThat(refused(() -> review.edit(p, r, "rev")).getMessage()).contains("EUR");
        settings.apply(java.util.Map.of("ENABLED_CURRENCIES", "INR,USD,EUR"), "test");
        assertThat(review.edit(p, r, "rev").currency()).isEqualTo("EUR");
    }

    @Test
    void a_missing_version_is_refused_and_a_stale_one_conflicts() {
        long p = payment("100.00", "INR", "Acme");
        assertThat(refused(() -> review.edit(p, payer(null, "B"), "rev")).status()).isEqualTo(400);
        review.edit(p, payer(0L, "B"), "rev1");
        ReviewException e = refused(() -> review.edit(p, payer(0L, "C"), "rev2"));
        assertThat(e.status()).isEqualTo(409);
        assertThat(e.code()).isEqualTo("VERSION_CONFLICT");
        assertThat(review.detail(p).payer()).isEqualTo("B");
        assertThat(review.edit(p, payer(1L, "C"), "rev2").version()).isEqualTo(2L);
    }

    @Test
    void approved_and_exported_payments_cannot_be_edited() {
        long c = customer("Acme");
        long inv = invoice(c, "INV-1", "100.00", "INR");
        long p = payment("100.00", "INR", "Acme");
        propose(p, inv, "100.00", MatchCase.EXACT, "0");
        review.approve(p, new ReviewModels.ApproveRequest(version(p), null, null, null), "rev");
        ReviewException e = refused(() -> review.edit(p, payer(version(p), "Other"), "rev"));
        assertThat(e.status()).isEqualTo(409);
        assertThat(e.getMessage()).contains("reopen");
        jdbc.update("UPDATE payment SET status = 'EXPORTED' WHERE id = ?", p);
        assertThat(refused(() -> review.edit(p, payer(version(p), "Other"), "rev")).status()).isEqualTo(409);
        assertThat(review.detail(p).payer()).isEqualTo("Acme");
    }

    @Test
    void changing_the_amount_of_a_proposed_payment_drops_its_proposal() {
        long c = customer("Acme");
        long inv = invoice(c, "INV-1", "100.00", "INR");
        long p = payment("100.00", "INR", "Acme");
        propose(p, inv, "100.00", MatchCase.EXACT, "0");

        PaymentDetail d = review.edit(p, new ReviewModels.EditRequest(version(p), null, "90.00", null, null, null, null, null, null, null), "rev");
        assertThat(d.status()).isEqualTo("NEW");
        assertThat(d.proposal()).isNull();
        assertThat(count("SELECT count(*) FROM proposal")).isZero();
        assertThat(count("SELECT count(*) FROM allocation")).isZero();
        assertThat(remaining(inv)).isEqualByComparingTo("100.00");
    }

    @Test
    void changing_only_the_narration_keeps_the_proposal() {
        long c = customer("Acme");
        long inv = invoice(c, "INV-1", "100.00", "INR");
        long p = payment("100.00", "INR", "Acme");
        propose(p, inv, "100.00", MatchCase.EXACT, "0");
        PaymentDetail d = review.edit(p, new ReviewModels.EditRequest(version(p), null, null, null, null, null, null, null, "note", null), "rev");
        assertThat(d.status()).isEqualTo("PROPOSED");
        assertThat(d.proposal()).isNotNull();
    }

    @Test
    void the_amount_of_a_payment_in_a_proposal_a_reviewer_edited_is_not_changed_silently() {
        long c = customer("Acme");
        long inv = invoice(c, "INV-1", "100.00", "INR");
        long p = payment("100.00", "INR", "Acme");
        propose(p, inv, "100.00", MatchCase.EXACT, "0");
        jdbc.update("UPDATE proposal SET edited = true");
        ReviewException e = refused(() -> review.edit(p, new ReviewModels.EditRequest(version(p), null, "90.00", null, null, null, null, null, null, null), "rev"));
        assertThat(e.status()).isEqualTo(409);
        assertThat(e.getMessage()).contains("unlink");
        assertThat(review.detail(p).amount()).isEqualByComparingTo("100.00");
    }

    private long manualRow() {
        return jdbc.queryForObject(
                "INSERT INTO payment(source, amount, currency, date, payer, status, return_entry, proposable, needs_manual_entry,"
                        + " source_page, ocr_confidence) VALUES ('CHECK_OCR', 0.00, 'INR', ?, 'Blurry Payer', 'UNMATCHED', false, false, true, 1,"
                        + " '{\"confidence\":{\"payer\":0.5},\"low\":[\"amount\",\"date\",\"payer\"]}'::jsonb) RETURNING id", Long.class, DAY);
    }

    @Test
    void a_manual_entry_row_becomes_new_only_when_one_edit_supplies_amount_date_and_credit() {
        long p = manualRow();
        // amount only: still waiting
        PaymentDetail d = review.edit(p, new ReviewModels.EditRequest(0L, null, "250.00", null, null, null, null, null, null, null), "rev");
        assertThat(d.status()).isEqualTo("UNMATCHED");
        assertThat(d.needsManualEntry()).isTrue();
        // date and CREDIT without an amount in this edit: still waiting
        d = review.edit(p, new ReviewModels.EditRequest(1L, null, null, null, "2025-01-20", null, null, null, null, "CREDIT"), "rev");
        assertThat(d.status()).isEqualTo("UNMATCHED");
        assertThat(d.needsManualEntry()).isTrue();
        // amount and date with the direction DEBIT: still waiting
        d = review.edit(p, new ReviewModels.EditRequest(2L, null, "250.00", null, "2025-01-20", null, null, null, null, "DEBIT"), "rev");
        assertThat(d.status()).isEqualTo("UNMATCHED");
        // all three together: promoted
        d = review.edit(p, new ReviewModels.EditRequest(d.version(), null, "250.00", null, "2025-01-20", null, null, null, null, "CREDIT"), "rev");
        assertThat(d.status()).isEqualTo("NEW");
        assertThat(d.proposable()).isTrue();
        assertThat(d.needsManualEntry()).isFalse();
        assertThat(d.direction()).isEqualTo("CREDIT");
        assertThat(d.lowConfidenceFields()).containsExactly("payer");
        assertThat(d.manuallyCorrectedFields()).containsExactlyInAnyOrder("amount", "date");
        assertThat(d.amount()).isEqualByComparingTo("250.00");
    }

    @Test
    void a_manual_entry_row_with_a_zero_amount_is_not_promoted() {
        long p = manualRow();
        refused(() -> review.edit(p, new ReviewModels.EditRequest(0L, null, "0", null, "2025-01-20", null, null, null, null, "CREDIT"), "rev"));
        PaymentDetail d = review.detail(p);
        assertThat(d.status()).isEqualTo("UNMATCHED");
        assertThat(d.needsManualEntry()).isTrue();
    }

    @Test
    void a_return_entry_cannot_be_made_proposable() {
        long p = payment("100.00", "INR", "Acme");
        jdbc.update("UPDATE payment SET status = 'UNMATCHED', proposable = false, return_entry = true WHERE id = ?", p);
        ReviewException e = refused(() -> review.edit(p, new ReviewModels.EditRequest(0L, null, null, null, null, null, null, null, null, "CREDIT"), "rev"));
        assertThat(e.status()).isEqualTo(409);
        assertThat(statusOf(p)).isEqualTo("UNMATCHED");
    }

    @Test
    void editing_a_payment_that_does_not_exist_is_a_404() {
        assertThat(refused(() -> review.edit(999999L, payer(0L, "x"), "rev")).status()).isEqualTo(404);
    }
}
