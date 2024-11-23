package com.openreconcile.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.openreconcile.AbstractPostgresTest;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
class SchemaTest extends AbstractPostgresTest {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    InvoiceRepository invoices;

    @Autowired
    CustomerRepository customers;

    @Autowired
    PaymentRepository payments;

    private String indexDef(String table, String index) {
        List<String> defs = jdbc.queryForList(
                "SELECT indexdef FROM pg_indexes WHERE tablename = ? AND indexname = ?",
                String.class, table, index);
        assertThat(defs).as("index %s on %s", index, table).hasSize(1);
        return defs.get(0);
    }

    @Test
    void money_keeps_four_decimals() {
        jdbc.update("INSERT INTO customer(external_ref, name) VALUES ('C-MONEY', 'Money Co')");
        Long customerId = jdbc.queryForObject(
                "SELECT id FROM customer WHERE external_ref = 'C-MONEY'", Long.class);
        jdbc.update("INSERT INTO invoice(customer_id, number, amount, currency, issue_date, due_date, remaining)"
                + " VALUES (?, 'INV-MONEY', 1250.5000, 'USD', DATE '2024-10-01', DATE '2024-10-31', 1250.5000)",
                customerId);
        BigDecimal amount = jdbc.queryForObject(
                "SELECT amount FROM invoice WHERE number = 'INV-MONEY'", BigDecimal.class);
        assertThat(amount).isEqualByComparingTo("1250.5000");
        assertThat(amount.scale()).isEqualTo(4);
    }

    @Test
    void duplicate_file_hash_rejected() {
        String live = "INSERT INTO import_file(name, original_name, sha256, kind, status) VALUES (?, ?, 'hash-live', 'ACH', ?)";
        try {
            jdbc.update(live, "a.ach", "a.ach", "DONE");
            // Two rows that hold the hash (QUEUED, RUNNING or DONE) are rejected.
            assertThatThrownBy(() -> jdbc.update(live, "b.ach", "b.ach", "QUEUED"))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> jdbc.update(live, "b.ach", "b.ach", "DONE"))
                    .isInstanceOf(DataIntegrityViolationException.class);
            // A DUPLICATE attempt and a FAILED import may share the hash.
            jdbc.update(live, "c.ach", "c.ach", "DUPLICATE");
            jdbc.update(live, "d.ach", "d.ach", "FAILED");
            jdbc.update(live, "e.ach", "e.ach", "FAILED");
        } finally {
            jdbc.update("DELETE FROM import_file WHERE sha256 = 'hash-live'");
        }
    }

    @Test
    void trigram_index_exists_on_customer_name() {
        assertThat(indexDef("customer", "idx_customer_name_trgm"))
                .containsIgnoringCase("gin").contains("gin_trgm_ops");
    }

    @Test
    void trigram_indexes_exist_on_payer_and_invoice_number() {
        assertThat(indexDef("payment", "idx_payment_payer_trgm")).contains("gin_trgm_ops");
        assertThat(indexDef("invoice", "idx_invoice_number_trgm")).contains("gin_trgm_ops");
    }

    @Test
    void tsvector_gin_index_exists_on_payment_narration() {
        String def = indexDef("payment", "idx_payment_narration_fts");
        assertThat(def).containsIgnoringCase("gin").contains("to_tsvector").contains("narration");
    }

    @Test
    void return_entry_defaults_to_false() {
        jdbc.update("INSERT INTO payment(source, amount, currency, date, status)"
                + " VALUES ('ACH', 10.0000, 'USD', DATE '2024-10-01', 'NEW')");
        Boolean flag = jdbc.queryForObject(
                "SELECT return_entry FROM payment ORDER BY id DESC LIMIT 1", Boolean.class);
        assertThat(flag).isFalse();
    }

    @Test
    void entities_round_trip_through_jpa_with_money_scale_and_defaults() {
        Customer c = customers.save(new Customer("C-JPA", "Jpa Co"));
        Invoice inv = invoices.save(new Invoice(c.getId(), "INV-JPA", new BigDecimal("1250.5000"), "USD",
                java.time.LocalDate.of(2024, 10, 1), java.time.LocalDate.of(2024, 10, 31)));
        Invoice read = invoices.findById(inv.getId()).orElseThrow();
        assertThat(read.getAmount()).isEqualByComparingTo("1250.5000");
        assertThat(read.getRemaining()).isEqualByComparingTo("1250.5000");

        Payment p = payments.save(new Payment(PaymentSource.ACH, new BigDecimal("10.0000"), "USD",
                java.time.LocalDate.of(2024, 10, 2)));
        Payment pr = payments.findById(p.getId()).orElseThrow();
        assertThat(pr.isReturnEntry()).isFalse();
        assertThat(pr.getStatus()).isEqualTo(PaymentStatus.NEW);
    }
}
