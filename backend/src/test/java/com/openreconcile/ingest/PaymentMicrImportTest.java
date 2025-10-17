package com.openreconcile.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.domain.ImportFile;
import com.openreconcile.domain.ImportFileRepository;
import com.openreconcile.plugin.api.Direction;
import com.openreconcile.plugin.api.ParseResult;
import com.openreconcile.plugin.api.PaymentRecord;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
class PaymentMicrImportTest extends IngestTestBase {
    private static final LocalDate D = LocalDate.of(2025, 9, 15);

    @Autowired ImportPersister persister;
    @Autowired ImportFileRepository files;
    @Autowired TransactionTemplate tx;

    private ImportPersister.Outcome run(PaymentRecord r) {
        String sha = UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", "");
        long id = files.save(new ImportFile("t.csv", sha, "tabular", ImportFile.RUNNING)).getId();
        return tx.execute(s -> persister.persist(id, ParseResult.ofPayments(List.of(r)), "USD"));
    }

    private static PaymentRecord check(String chequeNo, Map<String, String> attrs) {
        return new PaymentRecord(new BigDecimal("1250.00"), "USD", D, null, null, chequeNo, "Invoice 8841", "Acme",
                Direction.CREDIT, false, null, "CHECK", attrs);
    }

    @Test
    void ocr_micr_attribute_is_stored_on_the_payment() {
        var out = run(check("5521", Map.of("ocr.page", "1", "ocr.micr", " 021000021 1234567890 5521 ")));
        assertThat(out.imported()).isEqualTo(1);
        Map<String, Object> row = jdbc.queryForMap("SELECT source, micr FROM payment");
        assertThat(row.get("source")).isEqualTo("CHECK_OCR");
        assertThat(row.get("micr")).isEqualTo("021000021 1234567890 5521");
    }

    @Test
    void payments_without_a_micr_or_not_from_ocr_store_null() {
        run(new PaymentRecord(new BigDecimal("10.00"), "USD", D, null, "UTR1", null, null, "A", Direction.CREDIT,
                false, null, "STATEMENT"));
        run(check("5522", Map.of("ocr.page", "1")));
        run(check("5523", Map.of("ocr.micr", "   ")));
        List<String> micr = jdbc.queryForList("SELECT micr FROM payment ORDER BY id", String.class);
        assertThat(micr).containsExactly(null, null, null);
    }

    @Test
    void an_overlong_micr_is_bounded_to_the_column() {
        String longMicr = "021000021 " + "9".repeat(150);
        run(check("5524", Map.of("ocr.micr", longMicr)));
        String saved = jdbc.queryForObject("SELECT micr FROM payment", String.class);
        assertThat(saved).hasSize(100);
        assertThat(saved).startsWith("021000021 ");
    }
}
