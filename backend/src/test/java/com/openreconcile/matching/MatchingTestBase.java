package com.openreconcile.matching;

import com.openreconcile.AbstractPostgresTest;
import com.openreconcile.domain.Payment;
import com.openreconcile.domain.PaymentSource;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Empties the tables the finder reads and offers small insert helpers. */
abstract class MatchingTestBase extends AbstractPostgresTest {
    static final LocalDate PAY_DATE = LocalDate.of(2024, 12, 1);

    @Autowired protected JdbcTemplate jdbc;

    @BeforeEach
    void emptyTables() {
        jdbc.update("DELETE FROM allocation");
        jdbc.update("DELETE FROM proposal");
        jdbc.update("DELETE FROM payment");
        jdbc.update("DELETE FROM invoice");
        jdbc.update("DELETE FROM customer");
    }

    protected long customer(String name) {
        return jdbc.queryForObject(
                "INSERT INTO customer(external_ref, name) VALUES (?, ?) RETURNING id", Long.class,
                "C-" + System.nanoTime() + "-" + Math.abs(name.hashCode()), name);
    }

    /** An invoice due 5 days after the payment date, issued 20 days before it, remaining = amount. */
    protected long invoice(long customerId, String number, String amount, String currency) {
        return invoice(customerId, number, amount, currency, PAY_DATE.minusDays(20), PAY_DATE.plusDays(5), amount);
    }

    protected long invoice(long customerId, String number, String amount, String currency,
                           LocalDate issue, LocalDate due, String remaining) {
        return jdbc.queryForObject(
                "INSERT INTO invoice(customer_id, number, amount, currency, issue_date, due_date, remaining)"
                        + " VALUES (?, ?, ?::numeric, ?, ?, ?, ?::numeric) RETURNING id", Long.class,
                customerId, number, amount, currency, issue, due, remaining);
    }

    protected static Payment payment(String amount, String currency, String payer, String narration) {
        Payment p = new Payment(PaymentSource.STATEMENT, new BigDecimal(amount), currency, PAY_DATE);
        p.setPayer(payer);
        p.setNarration(narration);
        return p;
    }
}
