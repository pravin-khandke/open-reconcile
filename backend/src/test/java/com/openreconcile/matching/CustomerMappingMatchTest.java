package com.openreconcile.matching;

import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.domain.Payment;
import com.openreconcile.domain.PaymentRepository;
import com.openreconcile.domain.PaymentSource;
import com.openreconcile.mapping.CustomerMappingService;
import com.openreconcile.mapping.MappingModels.SaveMappingRequest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class CustomerMappingMatchTest extends MatchingTestBase {
    @Autowired CandidateFinder finder;
    @Autowired CustomerMappingService mappings;
    @Autowired PaymentRepository payments;
    @Autowired MatchingJob job;

    private static List<Long> ids(List<ScoredInvoice> l) {
        return l.stream().map(s -> s.invoice().getId()).toList();
    }

    private long insertPayment(String payer, String micr, String amount) {
        return jdbc.queryForObject("INSERT INTO payment(source, amount, currency, date, payer, utr, status,"
                        + " return_entry, proposable, micr) VALUES ('CHECK_OCR', ?::numeric, 'USD', ?, ?, ?, 'NEW',"
                        + " false, true, ?) RETURNING id", Long.class,
                new BigDecimal(amount), PAY_DATE, payer, "UTR" + System.nanoTime(), micr);
    }

    private Payment stored(long id) {
        return payments.findById(id).orElseThrow();
    }

    @Test
    void a_saved_payer_alias_identifies_the_customer_and_finds_the_invoice() {
        long acme = customer("Acme Traders");
        long inv = invoice(acme, "INV-77", "250.00", "USD");
        long p = insertPayment("XYZ Holdings", "999999999 12345678 1001", "250.00");
        mappings.saveForPayment(p, new SaveMappingRequest(acme, false, true), "rev");

        List<ScoredInvoice> out = finder.invoicesFor(stored(p));
        assertThat(ids(out)).containsExactly(inv);
        assertThat(out.get(0).reasons()).containsExactly(MatchReason.CUSTOMER_ALIAS);
        assertThat(out.get(0).score()).isBetween(Scorer.MAPPING_BASE, 1.0);
    }

    @Test
    void a_new_check_with_the_same_routing_and_account_matches_by_micr() {
        long beta = customer("Beta Corp");
        long inv = invoice(beta, "INV-88", "250.00", "USD");
        long first = insertPayment("Unrelated Name", "021000021 1234567890 5521", "250.00");
        mappings.saveForPayment(first, new SaveMappingRequest(beta, true, false), "rev");

        Payment nextCheck = new Payment(PaymentSource.CHECK_OCR, new BigDecimal("250.00"), "USD", PAY_DATE);
        nextCheck.setPayer("Another Name");
        nextCheck.setMicr("021000021 1234567890 9999");

        List<ScoredInvoice> out = finder.invoicesFor(nextCheck);
        assertThat(ids(out)).containsExactly(inv);
        assertThat(out.get(0).reasons()).containsExactly(MatchReason.MICR_MAPPING);
        assertThat(out.get(0).score()).isEqualTo(1.0);
    }

    @Test
    void alias_and_micr_mapped_to_the_same_customer_carry_both_reasons() {
        long gamma = customer("Gamma LLC");
        long inv = invoice(gamma, "INV-90", "120.00", "USD");
        long p = insertPayment("Alias Only", "021000021 5555555555 42", "120.00");
        mappings.saveForPayment(p, new SaveMappingRequest(gamma, true, true), "rev");

        List<ScoredInvoice> out = finder.invoicesFor(stored(p));
        assertThat(ids(out)).containsExactly(inv);
        assertThat(out.get(0).reasons()).containsExactly(MatchReason.CUSTOMER_ALIAS, MatchReason.MICR_MAPPING);
    }

    @Test
    void mappings_to_two_different_customers_are_not_guessed() {
        long alpha = customer("Alpha Co");
        long beta = customer("Beta Co");
        invoice(alpha, "INV-A", "100.00", "USD");
        invoice(beta, "INV-B", "100.00", "USD");
        long p1 = insertPayment("Zzz Payer", "021000021 1111111111 1", "100.00");
        mappings.saveForPayment(p1, new SaveMappingRequest(alpha, false, true), "rev");
        long p2 = insertPayment("Qqq Payer", "021000021 2222222222 2", "100.00");
        mappings.saveForPayment(p2, new SaveMappingRequest(beta, true, false), "rev");

        Payment both = new Payment(PaymentSource.CHECK_OCR, new BigDecimal("100.00"), "USD", PAY_DATE);
        both.setPayer("Zzz Payer");
        both.setMicr("021000021 2222222222 9");

        assertThat(finder.invoicesFor(both)).isEmpty();
    }

    @Test
    void customer_filter_restricts_the_mapping_stage() {
        long acme = customer("Acme Traders");
        long other = customer("Other Holdings");
        long inv = invoice(acme, "INV-77", "250.00", "USD");
        invoice(other, "INV-O", "250.00", "USD");
        long p = insertPayment("Zzz Payer", "999999999 12345678 1001", "250.00");
        mappings.saveForPayment(p, new SaveMappingRequest(acme, false, true), "rev");

        Payment stored = stored(p);
        assertThat(ids(finder.invoicesFor(stored, acme))).containsExactly(inv);
        assertThat(finder.invoicesFor(stored, other)).isEmpty();
    }

    @Test
    void the_matching_job_proposes_from_a_saved_alias_without_any_name_similarity() {
        long acme = customer("Acme Traders");
        long inv = invoice(acme, "INV-77", "250.00", "USD");
        long p = insertPayment("Unknown Remitter", "999999999 12345678 1001", "250.00");
        mappings.saveForPayment(p, new SaveMappingRequest(acme, false, true), "rev");

        job.run();

        assertThat(jdbc.queryForObject("SELECT status FROM payment WHERE id = ?", String.class, p)).isEqualTo("PROPOSED");
        assertThat(jdbc.queryForObject("SELECT invoice_id FROM allocation WHERE payment_id = ?", Long.class, p))
                .isEqualTo(inv);
        assertThat(jdbc.queryForObject("SELECT match_case FROM proposal", String.class)).isEqualTo("EXACT");
    }
}
