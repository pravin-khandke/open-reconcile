package com.openreconcile.mapping;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.openreconcile.AbstractPostgresTest;
import com.openreconcile.mapping.MappingModels.SaveMappingRequest;
import com.openreconcile.mapping.MappingModels.SaveMappingResponse;
import com.openreconcile.review.ReviewException;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
class CustomerMappingServiceTest extends AbstractPostgresTest {
    private static final LocalDate DAY = LocalDate.of(2025, 9, 15);

    @Autowired CustomerMappingService mappings;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM customer_alias");
        jdbc.update("DELETE FROM micr_mapping");
        jdbc.update("DELETE FROM audit_log WHERE action LIKE 'REVIEW_MAPPING_%'");
        jdbc.update("DELETE FROM allocation");
        jdbc.update("DELETE FROM proposal");
        jdbc.update("DELETE FROM payment");
        jdbc.update("DELETE FROM invoice");
        jdbc.update("DELETE FROM customer");
    }

    private long customer(String name) {
        return jdbc.queryForObject("INSERT INTO customer(external_ref, name) VALUES (?, ?) RETURNING id", Long.class,
                "C-" + System.nanoTime(), name);
    }

    private long payment(String payer, String micr) {
        return jdbc.queryForObject("INSERT INTO payment(source, amount, currency, date, payer, utr, status,"
                        + " return_entry, proposable, micr) VALUES ('CHECK_OCR', ?::numeric, 'USD', ?, ?, ?, 'NEW',"
                        + " false, true, ?) RETURNING id", Long.class,
                new BigDecimal("100.00"), DAY, payer, "UTR" + System.nanoTime(), micr);
    }

    private int count(String sql) {
        return jdbc.queryForObject(sql, Integer.class);
    }

    private static void assertRefused(Runnable action, int status, String code) {
        assertThatThrownBy(action::run).isInstanceOf(ReviewException.class).satisfies(e -> {
            ReviewException r = (ReviewException) e;
            assertThat(r.status()).isEqualTo(status);
            if (code != null) assertThat(r.code()).isEqualTo(code);
        });
    }

    @Test
    void saves_alias_and_micr_mappings_and_resolves_them() {
        long acme = customer("Acme Traders");
        long p = payment("Acme  Traders, Pvt. Ltd.", "021000021 1234567890 5521");

        SaveMappingResponse out = mappings.saveForPayment(p, new SaveMappingRequest(acme, true, true), "rev");

        assertThat(out.paymentId()).isEqualTo(p);
        assertThat(out.customerId()).isEqualTo(acme);
        assertThat(out.customerName()).isEqualTo("Acme Traders");
        assertThat(out.mappings()).extracting("kind").containsExactly("ALIAS", "MICR");
        assertThat(out.mappings()).extracting("key")
                .containsExactly("acme traders pvt ltd", "US:021000021:1234567890");
        assertThat(mappings.customerIdForAlias("ACME TRADERS PVT LTD")).isEqualTo(acme);
        assertThat(mappings.customerIdForAlias("acme traders pvt. ltd")).isEqualTo(acme);
        assertThat(mappings.customerIdForAlias("Somebody Else")).isNull();
        assertThat(mappings.customerIdForMicr(": 021000021 : 1234567890 5521")).isEqualTo(acme);
        assertThat(mappings.customerIdForMicr("021000021 1234567890 9999")).isEqualTo(acme);
        assertThat(mappings.customerIdForMicr("021000021 9999999999 5521")).isNull();
        assertThat(mappings.list().aliases()).hasSize(1);
        assertThat(mappings.list().aliases().get(0).customerName()).isEqualTo("Acme Traders");
        assertThat(mappings.list().micr()).hasSize(1);
        assertThat(mappings.list().micr().get(0).createdBy()).isEqualTo("rev");
        assertThat(count("SELECT count(*) FROM audit_log WHERE action = 'REVIEW_MAPPING_ALIAS' AND user_name = 'rev'"))
                .isEqualTo(1);
        assertThat(count("SELECT count(*) FROM audit_log WHERE action = 'REVIEW_MAPPING_MICR' AND user_name = 'rev'"))
                .isEqualTo(1);
    }

    @Test
    void saving_the_same_mapping_again_is_idempotent_and_does_not_duplicate_audit() {
        long acme = customer("Acme Traders");
        long p = payment("Acme Traders", "021000021 1234567890 5521");
        SaveMappingRequest request = new SaveMappingRequest(acme, true, true);
        SaveMappingResponse first = mappings.saveForPayment(p, request, "rev");
        SaveMappingResponse second = mappings.saveForPayment(p, request, "boss");

        assertThat(second.mappings()).extracting("id")
                .containsExactlyElementsOf(first.mappings().stream().map(m -> m.id()).toList());
        assertThat(count("SELECT count(*) FROM customer_alias")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM micr_mapping")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM audit_log WHERE action LIKE 'REVIEW_MAPPING_%'")).isEqualTo(2);
    }

    @Test
    void alias_conflict_with_another_customer_rolls_back_the_whole_request() {
        long acme = customer("Acme Traders");
        long beta = customer("Beta Ltd");
        long p1 = payment("Acme Traders", "021000021 111111111 1");
        mappings.saveForPayment(p1, new SaveMappingRequest(acme, false, true), "rev");

        long p2 = payment("ACME TRADERS", "021000021 222222222 2");
        assertRefused(() -> mappings.saveForPayment(p2, new SaveMappingRequest(beta, true, true), "rev"),
                409, "MAPPING_CONFLICT");
        assertThat(count("SELECT count(*) FROM customer_alias")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM micr_mapping")).isZero();
        assertThat(mappings.customerIdForMicr("021000021 222222222 2")).isNull();
    }

    @Test
    void micr_conflict_with_another_customer_is_refused() {
        long acme = customer("Acme Traders");
        long beta = customer("Beta Ltd");
        long p1 = payment("Acme Traders", "021000021 111111111 1");
        mappings.saveForPayment(p1, new SaveMappingRequest(acme, true, false), "rev");

        long p2 = payment("Beta Ltd", "021000021 111111111 9");
        assertRefused(() -> mappings.saveForPayment(p2, new SaveMappingRequest(beta, true, true), "rev"),
                409, "MAPPING_CONFLICT");
        assertThat(count("SELECT count(*) FROM customer_alias")).isZero();
        assertThat(count("SELECT count(*) FROM micr_mapping")).isEqualTo(1);
    }

    @Test
    void validation_refuses_missing_choices_unknown_ids_and_unusable_values() {
        long acme = customer("Acme Traders");
        long p = payment("Acme Traders", "021000021 1234567890 5521");
        assertRefused(() -> mappings.saveForPayment(p, null, "rev"), 400, "INVALID");
        assertRefused(() -> mappings.saveForPayment(p, new SaveMappingRequest(null, true, true), "rev"), 400, "INVALID");
        assertRefused(() -> mappings.saveForPayment(p, new SaveMappingRequest(acme, false, false), "rev"), 400, "INVALID");
        assertRefused(() -> mappings.saveForPayment(999999, new SaveMappingRequest(acme, true, true), "rev"), 404, "NOT_FOUND");
        assertRefused(() -> mappings.saveForPayment(p, new SaveMappingRequest(999999L, true, true), "rev"), 404, "NOT_FOUND");

        long noValues = payment(null, null);
        assertRefused(() -> mappings.saveForPayment(noValues, new SaveMappingRequest(acme, true, false), "rev"), 400, "INVALID");
        assertRefused(() -> mappings.saveForPayment(noValues, new SaveMappingRequest(acme, false, true), "rev"), 400, "INVALID");

        long badValues = payment("a", "abc");
        assertRefused(() -> mappings.saveForPayment(badValues, new SaveMappingRequest(acme, true, false), "rev"), 400, "INVALID");
        assertRefused(() -> mappings.saveForPayment(badValues, new SaveMappingRequest(acme, false, true), "rev"), 400, "INVALID");
        assertThat(count("SELECT count(*) FROM customer_alias")).isZero();
        assertThat(count("SELECT count(*) FROM micr_mapping")).isZero();
    }
}
