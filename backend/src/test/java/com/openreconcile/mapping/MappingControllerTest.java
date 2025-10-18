package com.openreconcile.mapping;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.openreconcile.AbstractPostgresTest;
import com.openreconcile.ingest.RequireAjaxHeader;
import com.openreconcile.mapping.MappingModels.MappingList;
import com.openreconcile.mapping.MappingModels.SaveMappingResponse;
import com.openreconcile.review.ReviewException;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.RequestMapping;

@SpringBootTest
class MappingControllerTest extends AbstractPostgresTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired MappingController controller;
    @Autowired JdbcTemplate jdbc;

    private final Authentication reviewer = new UsernamePasswordAuthenticationToken("rev", "pw");

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM customer_alias");
        jdbc.update("DELETE FROM micr_mapping");
        jdbc.update("DELETE FROM audit_log WHERE action LIKE 'REVIEW_MAPPING_%'");
        jdbc.update("DELETE FROM payment");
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
                new BigDecimal("100.00"), LocalDate.of(2025, 9, 15), payer, "UTR" + System.nanoTime(), micr);
    }

    @Test
    void save_parses_the_request_strictly_and_returns_the_saved_mappings() throws Exception {
        long acme = customer("Acme Traders");
        long p = payment("Acme Traders", "021000021 1234567890 5521");

        SaveMappingResponse out = controller.save(p, JSON.readTree(
                "{\"customerId\":" + acme + ",\"saveMicr\":true,\"saveAlias\":true}"), reviewer);

        assertThat(out.customerName()).isEqualTo("Acme Traders");
        assertThat(out.mappings()).hasSize(2);

        assertThatThrownBy(() -> controller.save(p, JSON.readTree(
                "{\"customerId\":" + acme + ",\"saveMicr\":true,\"unknown\":1}"), reviewer))
                .isInstanceOf(ReviewException.class)
                .satisfies(e -> assertThat(((ReviewException) e).status()).isEqualTo(400));
        assertThatThrownBy(() -> controller.save(p, null, reviewer))
                .isInstanceOf(ReviewException.class)
                .satisfies(e -> assertThat(((ReviewException) e).status()).isEqualTo(400));
    }

    @Test
    void save_reports_conflicts_and_unknown_payments_as_review_errors() throws Exception {
        long acme = customer("Acme Traders");
        long beta = customer("Beta Ltd");
        long p1 = payment("Acme Traders", "021000021 1234567890 5521");
        controller.save(p1, JSON.readTree("{\"customerId\":" + acme + ",\"saveMicr\":false,\"saveAlias\":true}"), reviewer);

        long p2 = payment("ACME TRADERS", "021000021 9999999999 5521");
        assertThatThrownBy(() -> controller.save(p2, JSON.readTree(
                "{\"customerId\":" + beta + ",\"saveMicr\":false,\"saveAlias\":true}"), reviewer))
                .isInstanceOf(ReviewException.class)
                .satisfies(e -> {
                    ReviewException r = (ReviewException) e;
                    assertThat(r.status()).isEqualTo(409);
                    assertThat(r.code()).isEqualTo("MAPPING_CONFLICT");
                });
        assertThatThrownBy(() -> controller.save(987654, JSON.readTree(
                "{\"customerId\":" + beta + ",\"saveMicr\":true,\"saveAlias\":false}"), reviewer))
                .isInstanceOf(ReviewException.class)
                .satisfies(e -> assertThat(((ReviewException) e).status()).isEqualTo(404));
    }

    @Test
    void list_returns_alias_and_micr_entries_with_customer_names() throws Exception {
        long acme = customer("Acme Traders");
        long p = payment("Acme Traders", "021000021 1234567890 5521");
        controller.save(p, JSON.readTree("{\"customerId\":" + acme + ",\"saveMicr\":true,\"saveAlias\":true}"), reviewer);

        MappingList list = controller.list();
        assertThat(list.aliases()).extracting("value").containsExactly("Acme Traders");
        assertThat(list.micr()).extracting("key").containsExactly("US:021000021:1234567890");
        assertThat(list.aliases()).extracting("customerName").containsExactly("Acme Traders");
    }

    @Test
    void save_needs_the_ajax_header_and_the_controller_lives_under_the_review_api() throws Exception {
        assertThat(MappingController.class.getAnnotation(RequestMapping.class).value()).containsExactly("/api/review");
        RequireAjaxHeader header = MappingController.class
                .getMethod("save", long.class, com.fasterxml.jackson.databind.JsonNode.class, Authentication.class)
                .getAnnotation(RequireAjaxHeader.class);
        assertThat(header).isNotNull();
        assertThat(header.multipart()).isFalse();
    }
}
