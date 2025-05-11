package com.openreconcile.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.openreconcile.AbstractPostgresTest;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class OutputProfileServiceTest extends AbstractPostgresTest {
    @Autowired OutputProfileService service;

    private static List<ColumnSpec> cols() {
        return new ArrayList<>(List.of(new ColumnSpec("PAYMENT_DATE", "Date"), new ColumnSpec("APPLIED_AMOUNT", "Amount")));
    }

    private static OutputProfile valid(String name) {
        return new OutputProfile(name, ProfileFormat.CSV, ",", true, "yyyy-MM-dd", "UTF-8", cols());
    }

    @Test
    void a_default_profile_is_seeded_and_valid() {
        OutputProfile d = service.list().stream().filter(p -> p.getName().equals("Default CSV")).findFirst().orElseThrow();
        assertThat(d.getFormat()).isEqualTo(ProfileFormat.CSV);
        assertThat(d.getDecimalSeparator()).isEqualTo(".");
        assertThat(d.getColumns()).isNotEmpty();
        service.validate(d);
    }

    @Test
    void create_round_trips_the_ordered_columns() {
        OutputProfile p = valid("round trip " + System.nanoTime());
        p.setUtf8Bom(true);
        p.setDelimiter(";");
        p.setDecimalSeparator(",");
        OutputProfile saved = service.create(p);
        OutputProfile found = service.findById(saved.getId()).orElseThrow();
        assertThat(found.getColumns()).containsExactly(new ColumnSpec("PAYMENT_DATE", "Date"), new ColumnSpec("APPLIED_AMOUNT", "Amount"));
        assertThat(found.isUtf8Bom()).isTrue();
        assertThat(found.getDecimalSeparator()).isEqualTo(",");
        assertThat(found.getEncoding()).isEqualTo("UTF-8");
    }

    @Test
    void names_are_unique_ignoring_case() {
        String n = "Unique " + System.nanoTime();
        service.create(valid(n));
        assertThatThrownBy(() -> service.create(valid(n.toUpperCase()))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("name");
    }

    private void rejects(java.util.function.Consumer<OutputProfile> change, String message) {
        OutputProfile p = valid("bad " + System.nanoTime());
        change.accept(p);
        assertThatThrownBy(() -> service.create(p)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining(message);
    }

    @Test
    void a_bad_delimiter_is_refused() {
        rejects(p -> p.setDelimiter("ab"), "delimiter");
        rejects(p -> p.setDelimiter("x"), "delimiter");
        rejects(p -> p.setDelimiter("\""), "delimiter");
        rejects(p -> p.setDelimiter(null), "delimiter");
        for (String ok : new String[] {",", ";", "\t", "|"}) {
            OutputProfile p = valid("delim " + System.nanoTime());
            p.setDelimiter(ok);
            service.validate(p);
        }
    }

    @Test
    void a_bad_date_format_is_refused() {
        rejects(p -> p.setDateFormat("yyyy-QQ-zz-nonsense("), "date format");
        rejects(p -> p.setDateFormat("HH:mm"), "date format");
        rejects(p -> p.setDateFormat(""), "date format");
    }

    @Test
    void a_bad_encoding_is_refused_and_the_whitelist_is_accepted() {
        rejects(p -> p.setEncoding("EBCDIC"), "encoding");
        rejects(p -> p.setEncoding("UTF-32"), "encoding");
        rejects(p -> { p.setEncoding("ISO-8859-1"); p.setUtf8Bom(true); }, "bom");
        for (String e : new String[] {"UTF-8", "ISO-8859-1", "windows-1252", "UTF-16LE"}) {
            OutputProfile p = valid("enc " + System.nanoTime());
            p.setEncoding(e);
            service.validate(p);
        }
    }

    @Test
    void a_bad_decimal_separator_is_refused() {
        rejects(p -> p.setDecimalSeparator(";"), "decimal");
        rejects(p -> p.setDecimalSeparator(",,"), "decimal");
        rejects(p -> p.setDecimalSeparator(","), "differ from the delimiter");
    }

    @Test
    void columns_are_checked() {
        rejects(p -> p.setColumns(new ArrayList<>()), "columns");
        rejects(p -> p.setColumns(new ArrayList<>(List.of(new ColumnSpec("PAYER", "A"), new ColumnSpec("CURRENCY", "a")))), "duplicate");
        rejects(p -> p.setColumns(new ArrayList<>(List.of(new ColumnSpec("NOT_A_FIELD", "A")))), "NOT_A_FIELD");
        rejects(p -> p.setColumns(new ArrayList<>(List.of(new ColumnSpec("PAYER", "x".repeat(101))))), "label");
        rejects(p -> p.setColumns(new ArrayList<>(List.of(new ColumnSpec("PAYER", "bad\nlabel")))), "label");
        rejects(p -> p.setColumns(new ArrayList<>(List.of(new ColumnSpec("PAYER", " ")))), "label");
    }

    @Test
    void the_name_is_checked() {
        rejects(p -> p.setName(" "), "name");
        rejects(p -> p.setName("x".repeat(129)), "name");
        rejects(p -> p.setName("a\u0000b"), "name");
    }

    @Test
    void every_export_field_has_a_documented_source() {
        for (ExportField f : ExportField.values()) assertThat(f.source()).isNotBlank();
        assertThat(ExportField.values()).hasSize(11);
    }
}
