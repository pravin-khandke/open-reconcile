package com.openreconcile.export;

import com.openreconcile.AbstractPostgresTest;
import com.openreconcile.admin.SettingKey;
import com.openreconcile.admin.SettingsService;
import com.openreconcile.profile.ColumnSpec;
import com.openreconcile.profile.OutputProfile;
import com.openreconcile.profile.OutputProfileService;
import com.openreconcile.profile.ProfileFormat;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/** Empties the tables an export touches, points OUTBOUND_PATH at a temp folder and builds approved payments. */
@SpringBootTest
abstract class ExportTestBase extends AbstractPostgresTest {
    static final LocalDate DAY = LocalDate.of(2025, 1, 15);

    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected ExportService export;
    @Autowired protected OutputProfileService profiles;
    @Autowired protected SettingsService settings;

    @TempDir protected Path out;

    @BeforeEach
    void emptyTables() {
        clean();
        settings.set(SettingKey.OUTBOUND_PATH, out.toString(), "test");
    }

    @AfterEach
    void cleanAfter() {
        clean();
    }

    private void clean() {
        jdbc.update("DELETE FROM export_batch_payment");
        jdbc.update("DELETE FROM export_batch");
        jdbc.update("DELETE FROM allocation");
        jdbc.update("DELETE FROM proposal");
        jdbc.update("DELETE FROM payment");
        jdbc.update("DELETE FROM invoice");
        jdbc.update("DELETE FROM customer");
        jdbc.update("DELETE FROM import_file");
        jdbc.update("DELETE FROM audit_log WHERE action = 'EXPORT'");
    }

    protected static List<ColumnSpec> cols(String... fieldsAndLabels) {
        List<ColumnSpec> c = new ArrayList<>();
        for (int i = 0; i < fieldsAndLabels.length; i += 2) c.add(new ColumnSpec(fieldsAndLabels[i], fieldsAndLabels[i + 1]));
        return c;
    }

    protected OutputProfile profile(ProfileFormat f, String name, String... fieldsAndLabels) {
        OutputProfile p = new OutputProfile(name + " " + System.nanoTime(), f, ",", true, "yyyy-MM-dd", "UTF-8", cols(fieldsAndLabels));
        return profiles.create(p);
    }

    protected OutputProfile csvProfile(String... fieldsAndLabels) {
        return profile(ProfileFormat.CSV, "csv", fieldsAndLabels);
    }

    protected long customer(String ref, String name) {
        return jdbc.queryForObject("INSERT INTO customer(external_ref, name) VALUES (?, ?) RETURNING id", Long.class, ref + "-" + System.nanoTime(), name);
    }

    protected long invoice(long customerId, String number, String amount) {
        return jdbc.queryForObject(
                "INSERT INTO invoice(customer_id, number, amount, currency, issue_date, due_date, remaining)"
                        + " VALUES (?, ?, ?::numeric, 'INR', ?, ?, 0) RETURNING id", Long.class,
                customerId, number, amount, DAY.minusDays(20), DAY.plusDays(5));
    }

    protected long payment(String status, LocalDate date, String payer, String amount) {
        return jdbc.queryForObject(
                "INSERT INTO payment(source, amount, currency, date, payer, reference, status, return_entry, proposable, approved_by, approved_at)"
                        + " VALUES ('STATEMENT', ?::numeric, 'INR', ?, ?, ?, ?, false, true, 'rev', now()) RETURNING id", Long.class,
                amount, date, payer, "REF-" + System.nanoTime(), status);
    }

    protected void allocate(long paymentId, long invoiceId, String amount, String status) {
        jdbc.update("INSERT INTO allocation(payment_id, invoice_id, amount, status) VALUES (?, ?, ?::numeric, ?)", paymentId, invoiceId, amount, status);
    }

    /** An APPROVED payment with one CONFIRMED allocation per given amount, each to its own invoice. */
    protected long approved(LocalDate date, String payer, String paymentAmount, String... allocations) {
        long cust = customer("C", "Customer of " + payer);
        long p = payment("APPROVED", date, payer, paymentAmount);
        int i = 0;
        for (String a : allocations) allocate(p, invoice(cust, "INV-" + p + "-" + (++i), a), a, "CONFIRMED");
        return p;
    }

    protected long approved(String payer, String amount) {
        return approved(DAY, payer, amount, amount);
    }

    protected long approved(LocalDate date, String payer, String amount) {
        return approved(date, payer, amount, amount);
    }

    protected String statusOf(long paymentId) {
        return jdbc.queryForObject("SELECT status FROM payment WHERE id = ?", String.class, paymentId);
    }

    protected long version(long paymentId) {
        return jdbc.queryForObject("SELECT version FROM payment WHERE id = ?", Long.class, paymentId);
    }

    protected int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    protected List<Path> files() throws IOException {
        try (Stream<Path> s = Files.list(out)) {
            return s.sorted().toList();
        }
    }

    protected String read(Path file, String charset) throws IOException {
        return new String(Files.readAllBytes(file), java.nio.charset.Charset.forName(charset));
    }

    protected void setOutbound(String raw) {
        jdbc.update("INSERT INTO setting(setting_key, setting_value, updated_by) VALUES ('OUTBOUND_PATH', ?, 'test')"
                + " ON CONFLICT (setting_key) DO UPDATE SET setting_value = EXCLUDED.setting_value", raw);
    }

    protected static Map<String, String> none() { return Map.of(); }
}
