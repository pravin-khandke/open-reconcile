package com.openreconcile.ingest.plugin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.openreconcile.AbstractPostgresTest;
import com.openreconcile.plugin.api.CustomerRecord;
import com.openreconcile.plugin.api.Direction;
import com.openreconcile.plugin.api.FileSample;
import com.openreconcile.plugin.api.InvoiceRecord;
import com.openreconcile.plugin.api.ParseContext;
import com.openreconcile.plugin.api.ParseException;
import com.openreconcile.plugin.api.ParseResult;
import com.openreconcile.plugin.api.PaymentRecord;
import com.openreconcile.profile.CanonicalField;
import com.openreconcile.profile.InputProfile;
import com.openreconcile.profile.InputProfileService;
import com.openreconcile.profile.ProfileFormat;
import com.openreconcile.profile.ProfileKind;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class BuiltinPluginsTest extends AbstractPostgresTest {
    private static final Path SAMPLES = Path.of("..", "sample-data");

    @Autowired ParserRegistry registry;
    @Autowired NachaPlugin nacha;
    @Autowired TabularPlugin tabular;
    @Autowired InputProfileService profiles;

    private static InputStream file(String name) throws IOException {
        return Files.newInputStream(SAMPLES.resolve(name));
    }

    private static FileSample sampleOf(String name) throws IOException {
        byte[] all = Files.readAllBytes(SAMPLES.resolve(name));
        return new FileSample(name, Arrays.copyOf(all, Math.min(all.length, 512)));
    }

    @Test
    void nacha_and_tabular_are_registered_as_builtin_plugins() {
        assertThat(registry.list())
                .filteredOn(PluginInfo::builtin)
                .extracting(PluginInfo::id)
                .contains("nacha", "tabular");
        assertThat(registry.list()).filteredOn(i -> i.id().equals("nacha") || i.id().equals("tabular"))
                .allSatisfy(i -> {
                    assertThat(i.enabled()).isTrue();
                    assertThat(i.loadError()).isNull();
                });
    }

    @Test
    void registry_picks_builtins_by_file() throws Exception {
        assertThat(registry.pick(sampleOf("sample.ach")).orElseThrow().id()).isEqualTo("nacha");
        assertThat(registry.pick(new FileSample("statement.csv", new byte[0])).orElseThrow().id())
                .isEqualTo("tabular");
        assertThat(registry.pick(new FileSample("book.XLSX", new byte[0])).orElseThrow().id()).isEqualTo("tabular");
    }

    @Test
    void nacha_supports_by_extension_or_content() {
        assertThat(nacha.supports(new FileSample("x.nacha", new byte[0]))).isTrue();
        assertThat(nacha.supports(new FileSample("x.ACH", new byte[0]))).isTrue();
        String rec = "101" + " ".repeat(91);
        assertThat(nacha.supports(new FileSample("noext", (rec + "\n5200").getBytes(StandardCharsets.UTF_8))))
                .isTrue();
        assertThat(nacha.supports(new FileSample("noext", (rec + "\r\n5200").getBytes(StandardCharsets.UTF_8))))
                .isTrue();
        assertThat(nacha.supports(new FileSample("noext", ("101" + " ".repeat(50) + "\n").getBytes(StandardCharsets.UTF_8))))
                .isFalse();
        assertThat(nacha.supports(new FileSample("noext", "hello".getBytes(StandardCharsets.UTF_8)))).isFalse();
    }

    @Test
    void nacha_plugin_maps_the_credit_sample() throws Exception {
        ParseResult res = nacha.parse(file("sample.ach"), ParseContext.empty());

        assertThat(res.payments()).hasSize(3);
        PaymentRecord first = res.payments().get(0);
        assertThat(first.amount()).isEqualByComparingTo("1250.00");
        assertThat(first.direction()).isEqualTo(Direction.CREDIT);
        assertThat(first.currency()).isEqualTo("USD");
        assertThat(first.sourceType()).isEqualTo("ACH");
        assertThat(first.returnEntry()).isFalse();
        assertThat(first.utr()).isNull();
        assertThat(first.reference()).isEqualTo("123456780000001");
        assertThat(first.payer()).isEqualTo("ACME SUPPLIES LLC");
        assertThat(first.entryDescription()).isEqualTo("VENDOR PAY");
        assertThat(first.narration()).startsWith("EXAMPLE PAY CO VENDOR PAY");
        assertThat(first.date()).isEqualTo(LocalDate.of(2024, 11, 15));
        assertThat(res.invoices()).isEmpty();
    }

    @Test
    void nacha_plugin_uses_currency_option() throws Exception {
        ParseResult res = nacha.parse(file("sample.ach"), new ParseContext(Map.of("currency", "CAD")));
        assertThat(res.payments()).extracting(PaymentRecord::currency).containsOnly("CAD");
    }

    @Test
    void nacha_plugin_flags_return_entries() throws Exception {
        ParseResult res = nacha.parse(file("sample-returns.ach"), ParseContext.empty());

        PaymentRecord r = res.payments().get(0);
        assertThat(r.returnEntry()).isTrue();
        assertThat(r.direction()).isEqualTo(Direction.DEBIT);
        assertThat(r.amount()).isEqualByComparingTo("1250.00");
        assertThat(r.entryDescription()).isEqualTo("RETURN");
    }

    @Test
    void nacha_plugin_turns_a_bad_file_into_a_parse_exception() {
        assertThatThrownBy(() -> nacha.parse(new ByteArrayInputStream("garbage".getBytes(StandardCharsets.UTF_8)),
                ParseContext.empty())).isInstanceOf(ParseException.class);
    }

    @Test
    void tabular_without_input_profile_id_raises_a_clear_error() {
        assertThatThrownBy(() -> tabular.parse(new ByteArrayInputStream(new byte[0]), ParseContext.empty()))
                .isInstanceOf(ParseException.class)
                .hasMessageContaining("inputProfileId");
    }

    @Test
    void tabular_with_unknown_profile_raises_a_clear_error() {
        ParseContext ctx = new ParseContext(Map.of("inputProfileId", "999999"));
        assertThatThrownBy(() -> tabular.parse(new ByteArrayInputStream(new byte[0]), ctx))
                .isInstanceOf(ParseException.class)
                .hasMessageContaining("999999");
        assertThatThrownBy(() -> tabular.parse(new ByteArrayInputStream(new byte[0]),
                new ParseContext(Map.of("inputProfileId", "abc"))))
                .isInstanceOf(ParseException.class)
                .hasMessageContaining("abc");
    }

    @Test
    void tabular_maps_a_bank_statement_and_negative_amount_is_a_debit() throws Exception {
        InputProfile p = profiles.create(new InputProfile("us-stmt-7a", ProfileKind.BANK_STATEMENT, ProfileFormat.CSV,
                ",", true, "MM/dd/yyyy", Map.of(
                        CanonicalField.DATE, "Posting Date", CanonicalField.NARRATION, "Description",
                        CanonicalField.CHEQUE_NO, "Check Number", CanonicalField.AMOUNT, "Amount",
                        CanonicalField.CURRENCY, "Currency")));
        ParseContext ctx = new ParseContext(Map.of("inputProfileId", String.valueOf(p.getId())));

        ParseResult res = tabular.parse(file("us-bank-statement.csv"), ctx);

        assertThat(res.payments()).hasSize(5);
        PaymentRecord credit = res.payments().get(0);
        assertThat(credit.amount()).isEqualByComparingTo("1250.50");
        assertThat(credit.direction()).isEqualTo(Direction.UNKNOWN);
        assertThat(credit.sourceType()).isEqualTo("STATEMENT");
        assertThat(credit.currency()).isEqualTo("USD");
        assertThat(credit.date()).isEqualTo(LocalDate.of(2025, 9, 28));
        assertThat(res.payments().get(1).chequeNo()).isEqualTo("1042");
        PaymentRecord fee = res.payments().get(2);
        assertThat(fee.amount()).isEqualByComparingTo("25.00");
        assertThat(fee.direction()).isEqualTo(Direction.DEBIT);
        assertThat(res.payments().get(4).direction()).isEqualTo(Direction.DEBIT);
        assertThat(res.payments().get(4).amount()).isEqualByComparingTo("500.00");
    }

    @Test
    void tabular_maps_invoices_and_customers() throws Exception {
        InputProfile inv = profiles.create(new InputProfile("inv-7a", ProfileKind.INVOICES, ProfileFormat.CSV, ",",
                true, "yyyy-MM-dd", Map.of(
                        CanonicalField.INVOICE_NO, "No", CanonicalField.CUSTOMER_REF, "Cust",
                        CanonicalField.AMOUNT, "Amt", CanonicalField.DATE, "Issued", CanonicalField.DUE_DATE, "Due")));
        String csv = "No,Cust,Amt,Issued,Due\nINV-1,C1,100.00,2025-01-01,2025-01-31\nINV-2,C2,5,2025-02-01,\n";
        ParseResult res = tabular.parse(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)),
                new ParseContext(Map.of("inputProfileId", String.valueOf(inv.getId()), "currency", "EUR")));
        assertThat(res.invoices()).hasSize(2);
        InvoiceRecord i = res.invoices().get(0);
        assertThat(i.invoiceNumber()).isEqualTo("INV-1");
        assertThat(i.customerRef()).isEqualTo("C1");
        assertThat(i.amount()).isEqualByComparingTo(new BigDecimal("100"));
        assertThat(i.currency()).isEqualTo("EUR");
        assertThat(i.issueDate()).isEqualTo(LocalDate.of(2025, 1, 1));
        assertThat(i.dueDate()).isEqualTo(LocalDate.of(2025, 1, 31));
        assertThat(res.invoices().get(1).dueDate()).isNull();

        InputProfile cust = profiles.create(new InputProfile("cust-7a", ProfileKind.CUSTOMERS, ProfileFormat.CSV, ",",
                true, "yyyy-MM-dd", Map.of(CanonicalField.CUSTOMER_REF, "Ref", CanonicalField.CUSTOMER_NAME, "Name")));
        ParseResult cr = tabular.parse(new ByteArrayInputStream("Ref,Name\nC1,Acme\n".getBytes(StandardCharsets.UTF_8)),
                new ParseContext(Map.of("inputProfileId", String.valueOf(cust.getId()))));
        assertThat(cr.customers()).containsExactly(new CustomerRecord("C1", "Acme"));
    }

    @Test
    void tabular_bad_amount_reports_the_file_row() {
        InputProfile p = profiles.create(new InputProfile("bad-7a", ProfileKind.BANK_STATEMENT, ProfileFormat.CSV, ",",
                true, "yyyy-MM-dd", Map.of(CanonicalField.DATE, "D", CanonicalField.AMOUNT, "A")));
        String csv = "D,A\n2025-01-01,1.00\n2025-01-02,oops\n";
        assertThatThrownBy(() -> tabular.parse(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)),
                new ParseContext(Map.of("inputProfileId", String.valueOf(p.getId())))))
                .isInstanceOfSatisfying(ParseException.class, e -> assertThat(e.getRow()).isEqualTo(3));
    }
}
