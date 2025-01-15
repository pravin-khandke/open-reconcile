package com.openreconcile.matching;

import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.domain.Payment;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * 20,000 customers, invoices and payments, analysed. Checks that the generated SQL uses the intended
 * indexes (plain EXPLAIN, no enable_seqscan tricks) and that a search stays fast.
 */
@SpringBootTest
class CandidateFinderScaleTest extends MatchingTestBase {
    private static final int ROWS = 20_000;
    /** Customers outnumber invoice holders, as with a real ledger. Tiny tables make the planner prefer a scan. */
    private static final int CUSTOMERS = 100_000;
    @Autowired CandidateFinder finder;

    /** Loads once for the class. MatchingTestBase empties the tables before each test, so reload lazily. */
    private void load() {
        jdbc.update("DELETE FROM allocation");
        jdbc.update("DELETE FROM proposal");
        jdbc.update("DELETE FROM payment");
        jdbc.update("DELETE FROM invoice");
        jdbc.update("DELETE FROM customer");
        jdbc.update("INSERT INTO customer(external_ref, name)"
                + " SELECT 'C' || g, substr(md5(g::text), 1, 6) || ' ' || substr(md5((g * 7)::text), 1, 7) || ' Pvt Ltd'"
                + " FROM generate_series(1, ?) g", CUSTOMERS);
        jdbc.update("INSERT INTO customer(external_ref, name) VALUES ('C-ACME', 'Acme Traders Pvt Ltd')");
        // Due dates spread over about two years, 70% still open.
        jdbc.update("INSERT INTO invoice(customer_id, number, amount, currency, issue_date, due_date, remaining)"
                + " SELECT c.id, 'INV-' || (100000 + row_number() OVER ()), 100 + (c.id % 900), 'USD',"
                + " DATE '2023-01-01' + ((c.id * 37) % 730)::int - 20, DATE '2023-01-01' + ((c.id * 37) % 730)::int,"
                + " CASE WHEN c.id % 10 < 7 THEN 100 + (c.id % 900) ELSE 0 END"
                + " FROM customer c WHERE c.external_ref <> 'C-ACME' AND c.id % 5 = 0");
        long acme = jdbc.queryForObject("SELECT id FROM customer WHERE external_ref = 'C-ACME'", Long.class);
        invoice(acme, "INV-777777", "250", "USD");
        jdbc.update("INSERT INTO payment(source, amount, currency, date, narration, status)"
                + " SELECT 'STATEMENT', 100 + (g % 900), 'USD', DATE '2024-01-01' + (g % 300),"
                + " 'neft ' || substr(md5(g::text), 1, 8) || ' ' || substr(md5((g * 3)::text), 1, 8) || ' settlement',"
                + " 'APPROVED' FROM generate_series(1, ?) g", ROWS);
        jdbc.execute("ANALYZE customer");
        jdbc.execute("ANALYZE invoice");
        jdbc.execute("ANALYZE payment");
    }

    private String plan(String sql, Object... args) {
        return jdbc.execute((java.sql.Connection con) -> {
            try (Statement st = con.createStatement()) {
                st.execute("SET pg_trgm.similarity_threshold = 0.3");
            }
            try (PreparedStatement ps = con.prepareStatement("EXPLAIN " + sql)) {
                for (int i = 0; i < args.length; i++) {
                    if (args[i] instanceof String[] a) ps.setArray(i + 1, con.createArrayOf("text", a));
                    else ps.setObject(i + 1, args[i]);
                }
                StringBuilder sb = new StringBuilder();
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) sb.append(rs.getString(1)).append('\n');
                }
                return sb.toString();
            } finally {
                try (Statement st = con.createStatement()) {
                    st.execute("RESET pg_trgm.similarity_threshold");
                }
            }
        });
    }

    @Test
    void generated_sql_uses_the_intended_indexes() {
        load();
        LocalDate from = PAY_DATE.minusDays(30);
        LocalDate to = PAY_DATE.plusDays(30);

        String trigram = plan(CandidateFinder.CUSTOMER_TRIGRAM_SQL, "acme traders");
        assertThat(trigram).contains("idx_customer_name_trgm").doesNotContain("Seq Scan on customer");

        String key = plan(CandidateFinder.keySql(false), new String[] {"inv777777", "abc"}, "USD");
        assertThat(key).contains("idx_invoice_number_norm").doesNotContain("Seq Scan on invoice");

        String lev = plan(CandidateFinder.levenshteinSql(false), new String[] {"inv77777"}, "USD", from, to, from, to,
                PAY_DATE);
        assertThat(lev).contains("idx_invoice_open_due").contains("idx_invoice_open_issue")
                .doesNotContain("Seq Scan on invoice");

        String fts = plan(CandidateFinder.FULLTEXT_CUSTOMERS_SQL, "retainer", -1L);
        assertThat(fts).contains("idx_payment_narration_fts").doesNotContain("Seq Scan on payment");
    }

    @Test
    void invoicesFor_stays_fast_with_20000_invoices() throws Exception {
        load();
        List<Long> millis = new ArrayList<>();
        for (int run = 0; run < 20; run++) {
            Payment p = payment("250", "USD", "ACME TRADERS PRIVATE LIMITED",
                    "NEFT acme traders INV-77777 and INV-1005O1 settlement " + run);
            p.setUtr("UTR" + run);
            long t0 = System.nanoTime();
            List<ScoredInvoice> out = finder.invoicesFor(p);
            millis.add((System.nanoTime() - t0) / 1_000_000);
            assertThat(out).isNotEmpty();
            assertThat(out.get(0).invoice().getNumber()).isEqualTo("INV-777777");
        }
        long worst = millis.stream().mapToLong(Long::longValue).max().orElseThrow();
        Files.writeString(Path.of("target", "matching-perf.txt"),
                "invoicesFor over " + ROWS + " invoices, ms per call: " + millis + "\n");
        long median = millis.stream().sorted().toList().get(millis.size() / 2);
        assertThat(median).as("median of %s ms", millis).isLessThan(500);
        assertThat(worst).as("slowest of %s ms", millis).isLessThan(2000);
    }
}
