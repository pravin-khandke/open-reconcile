package com.openreconcile.matching;

import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.domain.Payment;
import com.openreconcile.domain.PaymentRepository;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * 50,000 open invoices of 5,000 customers, loaded with JDBC batches and analysed. The whole per-payment
 * pipeline (candidate search, combination search, classification) must stay well under 2 seconds for a
 * payment, whatever its case.
 */
@SpringBootTest
class MatchingPerformanceTest extends MatchingTestBase {
    private static final int CUSTOMERS = 5_000;
    private static final int PER_CUSTOMER = 10;
    private static final int SAMPLE_EVERY = 250;   // every 250th customer pays: 20 payments
    private static final LocalDate PAID = LocalDate.of(2024, 12, 1);

    @Autowired ProposalEngine engine;
    @Autowired PaymentRepository payments;

    /** 50,000 rows are not left behind for the next test class. */
    @org.junit.jupiter.api.AfterEach
    void dropRows() {
        emptyTables();
    }

    private static String name(int i) {
        return Integer.toHexString(i * 2654435).substring(0, 3) + "x" + i + " Traders Pvt Ltd";
    }

    private static BigDecimal amount(int customer, int j) {
        return new BigDecimal(100 + ((customer * 31 + j * 17) % 900)).add(new BigDecimal("0.25").multiply(BigDecimal.valueOf(j)));
    }

    private void load() {
        List<Object[]> customers = new ArrayList<>();
        for (int i = 1; i <= CUSTOMERS; i++) customers.add(new Object[] {"PERF-" + i, name(i)});
        jdbc.batchUpdate("INSERT INTO customer(external_ref, name) VALUES (?, ?)", customers, 1000,
                (ps, a) -> {
                    ps.setString(1, (String) a[0]);
                    ps.setString(2, (String) a[1]);
                });
        java.util.Map<String, Long> idByRef = new java.util.HashMap<>();
        jdbc.query("SELECT external_ref, id FROM customer WHERE external_ref LIKE 'PERF-%'",
                rs -> { idByRef.put(rs.getString(1), rs.getLong(2)); });
        assertThat(idByRef).hasSize(CUSTOMERS);
        List<Object[]> rows = new ArrayList<>(CUSTOMERS * PER_CUSTOMER);
        for (int i = 1; i <= CUSTOMERS; i++) {
            long customerId = idByRef.get("PERF-" + i);
            for (int j = 0; j < PER_CUSTOMER; j++) {
                boolean sampled = i % SAMPLE_EVERY == 0;
                // Sampled customers owe inside the date window, the others are spread over two years.
                LocalDate due = sampled ? PAID.plusDays(j - 4) : LocalDate.of(2023, 1, 1).plusDays((i * 37L + j * 11L) % 730);
                rows.add(new Object[] {customerId, "INV-" + i + "-" + j, amount(i, j), "INR", due.minusDays(20), due});
            }
        }
        jdbc.batchUpdate("INSERT INTO invoice(customer_id, number, amount, currency, issue_date, due_date, remaining)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?)", rows, 2000, (ps, r) -> {
                    ps.setLong(1, (Long) r[0]);
                    ps.setString(2, (String) r[1]);
                    ps.setBigDecimal(3, (BigDecimal) r[2]);
                    ps.setString(4, (String) r[3]);
                    ps.setObject(5, r[4]);
                    ps.setObject(6, r[5]);
                    ps.setBigDecimal(7, (BigDecimal) r[2]);
                });
        jdbc.execute("ANALYZE customer");
        jdbc.execute("ANALYZE invoice");
    }

    @Test
    void performance_50000_invoices_under_2_seconds_per_payment() throws Exception {
        load();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM invoice WHERE remaining > 0", Integer.class)).isEqualTo(50_000);

        List<Payment> sample = new ArrayList<>();
        List<MatchCase> expected = new ArrayList<>();
        int n = 0;
        for (int i = SAMPLE_EVERY; i <= CUSTOMERS; i += SAMPLE_EVERY, n++) {
            BigDecimal pay;
            MatchCase want;
            switch (n % 4) {
                case 0 -> { pay = amount(i, 0).add(amount(i, 1)).add(amount(i, 2)); want = MatchCase.SPLIT; }
                case 1 -> { pay = amount(i, 3); want = MatchCase.EXACT; }
                case 2 -> { pay = amount(i, 4).add(new BigDecimal("25.00")); want = MatchCase.OVERPAYMENT; }
                default -> { pay = amount(i, 5).subtract(new BigDecimal("40.00")); want = MatchCase.UNDERPAYMENT; }
            }
            Payment p = payment(pay.toPlainString(), "INR", name(i), "NEFT");
            sample.add(payments.save(p));
            expected.add(want);
        }

        // One call outside the timing warms the JVM, the query plans and the connection pool.
        engine.propose(sample.get(0), Duration.ofSeconds(5));

        List<Long> millis = new ArrayList<>();
        int matched = 0;
        for (int k = 0; k < sample.size(); k++) {
            long t0 = System.nanoTime();
            Optional<MatchProposal> m = engine.propose(sample.get(k), Duration.ofSeconds(5));
            millis.add((System.nanoTime() - t0) / 1_000_000);
            assertThat(m).as("payment %d", k).isPresent();
            if (m.get().matchCase() == expected.get(k)) matched++;
        }
        long worst = millis.stream().mapToLong(Long::longValue).max().orElseThrow();
        long median = millis.stream().sorted().toList().get(millis.size() / 2);
        Files.writeString(Path.of("target", "matching-perf-pipeline.txt"),
                "proposal pipeline over 50000 invoices, ms per payment: " + millis + "\nmedian " + median
                        + " ms, worst " + worst + " ms, expected case found " + matched + " of " + sample.size() + "\n");
        assertThat(median).as("median of %s ms", millis).isLessThan(500);
        assertThat(worst).as("slowest of %s ms", millis).isLessThan(2000);
        assertThat(matched).as("cases found").isGreaterThanOrEqualTo(sample.size() - 2);
    }
}
