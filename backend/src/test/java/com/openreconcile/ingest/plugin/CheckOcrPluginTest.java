package com.openreconcile.ingest.plugin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.openreconcile.admin.SettingKey;
import com.openreconcile.admin.SettingsService;
import com.openreconcile.domain.ImportFile;
import com.openreconcile.ingest.ImportService;
import com.openreconcile.ingest.ImportSource;
import com.openreconcile.ingest.IngestTestBase;
import com.openreconcile.ingest.ocr.CheckExtractor;
import com.openreconcile.ingest.ocr.CheckImages;
import com.openreconcile.ingest.ocr.OcrService;
import com.openreconcile.plugin.api.Direction;
import com.openreconcile.plugin.api.FileSample;
import com.openreconcile.plugin.api.ParseContext;
import com.openreconcile.plugin.api.ParseException;
import com.openreconcile.plugin.api.ParseResult;
import com.openreconcile.plugin.api.PaymentRecord;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class CheckOcrPluginTest extends IngestTestBase {
    @Autowired CheckOcrPlugin plugin;
    @Autowired OcrService ocr;
    @Autowired CheckExtractor extractor;
    @Autowired ParserRegistry registry;
    @Autowired ImportService service;

    private void needEngine() {
        Assumptions.assumeTrue(ocr.isAvailable(), "Tesseract is not installed: " + ocr.unavailableReason());
    }

    private ParseResult parse(byte[] bytes, String currency) throws ParseException {
        return plugin.parse(new ByteArrayInputStream(bytes), new ParseContext(Map.of("currency", currency)));
    }

    private ImportFile upload(String name, byte[] bytes, String currency) throws Exception {
        return service.submitTracked(name, bytes, Optional.empty(), Optional.of(currency), ImportSource.UPLOAD, "alice")
                .done().get(120, TimeUnit.SECONDS);
    }

    // ---- the five scenarios of the task brief

    @Test
    void extracts_amount_and_check_number_from_sample() throws Exception {
        needEngine();
        ParseResult r = parse(CheckImages.png(CheckImages.us()), "USD");
        assertThat(r.payments()).hasSize(1);
        PaymentRecord p = r.payments().get(0);
        assertThat(p.amount()).isEqualByComparingTo("1250.00");
        assertThat(p.chequeNo()).isEqualTo("5521");
        assertThat(p.date()).isEqualTo(LocalDate.of(2025, 9, 28));
        assertThat(p.payer()).isEqualTo("Acme Trading Co");
        assertThat(p.currency()).isEqualTo("USD");
        assertThat(p.direction()).isEqualTo(Direction.CREDIT);
        assertThat(p.sourceType()).isEqualTo("CHECK");
        assertThat(p.reference()).isNull();
        assertThat(p.utr()).isNull();
        assertThat(p.narration()).contains("021000021").contains("Invoice 8841");
        assertThat(p.attributes()).containsEntry("ocr.page", "1").doesNotContainKey("ocr.manual_entry")
                .doesNotContainKey("ocr.low.amount").doesNotContainKey("ocr.low.chequeNo");
        assertThat(Double.parseDouble(p.attributes().get("ocr.confidence.amount"))).isBetween(0.7, 1.0);
        assertThat(p.attributes().get("ocr.micr")).contains("021000021");
    }

    @Test
    void multi_page_pdf_gives_one_payment_per_page() throws Exception {
        needEngine();
        byte[] pdf = CheckImages.pdf(List.of(CheckImages.us(), CheckImages.usSecond(), CheckImages.us()));
        ParseResult r = parse(pdf, "USD");
        assertThat(r.payments()).hasSize(3);
        assertThat(r.payments()).extracting(p -> p.attributes().get("ocr.page")).containsExactly("1", "2", "3");
        assertThat(r.payments().get(1).amount()).isEqualByComparingTo("310.75");
        assertThat(r.payments().get(1).chequeNo()).isEqualTo("5522");
        assertThat(r.payments().get(1).date()).isEqualTo(LocalDate.of(2025, 10, 3));
    }

    @Test
    void low_confidence_field_is_flagged() throws Exception {
        needEngine();
        ParseResult r = parse(CheckImages.png(CheckImages.lowConfidenceAmount(6, 0, 7)), "USD");
        PaymentRecord p = r.payments().get(0);
        assertThat(p.attributes()).containsEntry("ocr.low.amount", "true");
        // the rest of the check is still read and not flagged
        assertThat(p.chequeNo()).isEqualTo("5521");
        assertThat(p.attributes()).doesNotContainKey("ocr.low.chequeNo");
        assertThat(r.warnings()).anyMatch(w -> w.contains("page 1") && w.contains("amount"));
    }

    @Test
    void unreadable_page_creates_payment_needing_manual_entry() throws Exception {
        needEngine();
        ImportFile f = upload("blank.png", CheckImages.png(CheckImages.blank()), "USD");
        assertThat(f.getStatus()).isEqualTo("DONE");
        assertThat(f.getKind()).isEqualTo("check-ocr");
        var row = jdbc.queryForMap("SELECT source, status, proposable, needs_manual_entry, amount, source_page, "
                + "ocr_confidence->'low' AS low FROM payment");
        assertThat(row.get("source")).isEqualTo("CHECK_OCR");
        assertThat(row.get("status")).isEqualTo("UNMATCHED");
        assertThat(row.get("proposable")).isEqualTo(false);
        assertThat(row.get("needs_manual_entry")).isEqualTo(true);
        assertThat((BigDecimal) row.get("amount")).isEqualByComparingTo("0");
        assertThat(row.get("source_page")).isEqualTo(1);
        assertThat(row.get("low").toString()).contains("amount", "payer", "date", "chequeNo", "micr");
    }

    @Test
    void indian_cheque_9_digit_micr_extracted() throws Exception {
        needEngine();
        ParseResult r = parse(CheckImages.png(CheckImages.indian()), "INR");
        PaymentRecord p = r.payments().get(0);
        assertThat(p.attributes().get("ocr.micr")).contains("400002012");
        assertThat(p.chequeNo()).isEqualTo("123456");
        assertThat(p.amount()).isEqualByComparingTo("125000.00");
        assertThat(p.date()).isEqualTo(LocalDate.of(2025, 9, 28));   // dd/mm/yyyy for INR
        assertThat(p.payer()).isEqualTo("Rao and Sons Trading Pvt Ltd");
        assertThat(p.currency()).isEqualTo("INR");
        assertThat(p.narration()).contains("Invoice 2210");
    }

    // ---- more engine based checks

    @Test
    void the_committed_sample_files_are_read() throws Exception {
        needEngine();
        java.nio.file.Path dir = java.nio.file.Path.of("..", "sample-data", "checks");
        PaymentRecord us = parse(java.nio.file.Files.readAllBytes(dir.resolve("us-check.png")), "USD").payments().get(0);
        assertThat(us.amount()).isEqualByComparingTo("1250.00");
        PaymentRecord in = parse(java.nio.file.Files.readAllBytes(dir.resolve("indian-cheque.png")), "INR").payments().get(0);
        assertThat(in.amount()).isEqualByComparingTo("125000.00");
        assertThat(parse(java.nio.file.Files.readAllBytes(dir.resolve("us-checks-3-pages.pdf")), "USD").payments()).hasSize(3);
    }

    @Test
    void a_slightly_rotated_check_is_still_read() throws Exception {
        needEngine();
        PaymentRecord p = parse(CheckImages.png(CheckImages.rotated(2.0)), "USD").payments().get(0);
        assertThat(p.amount()).isEqualByComparingTo("1250.00");
        assertThat(p.chequeNo()).isEqualTo("5521");
    }

    @Test
    void a_noisy_check_never_gets_a_confident_wrong_amount() throws Exception {
        needEngine();
        PaymentRecord p = parse(CheckImages.png(CheckImages.noisy(1)), "USD").payments().get(0);
        if (p.attributes().containsKey("ocr.manual_entry")) {
            assertThat(p.amount()).isEqualByComparingTo("0");
            assertThat(p.direction()).isEqualTo(Direction.UNKNOWN);
        } else {
            assertThat(p.amount().compareTo(new BigDecimal("1250.00")) == 0
                    || "true".equals(p.attributes().get("ocr.low.amount"))).isTrue();
        }
    }

    @Test
    void a_jpeg_is_read_like_a_png() throws Exception {
        needEngine();
        PaymentRecord p = parse(CheckImages.jpeg(CheckImages.us()), "USD").payments().get(0);
        assertThat(p.amount()).isEqualByComparingTo("1250.00");
    }

    @Test
    void a_check_pdf_goes_through_the_whole_import_pipeline() throws Exception {
        needEngine();
        byte[] pdf = CheckImages.pdf(List.of(CheckImages.us(), CheckImages.usSecond(), CheckImages.blank()));
        ImportFile f = upload("checks.pdf", pdf, "USD");
        assertThat(f.getStatus()).as(f.getMessage()).isEqualTo("DONE");
        assertThat(f.getKind()).isEqualTo("check-ocr");
        assertThat(f.getRowsImported()).isEqualTo(3);
        var rows = jdbc.queryForList("SELECT source, status, source_page, needs_manual_entry, cheque_no, "
                + "ocr_confidence->'confidence'->>'amount' AS amount_conf, ocr_confidence->'low' AS low "
                + "FROM payment ORDER BY source_page");
        assertThat(rows).hasSize(3);
        assertThat(rows).extracting(m -> m.get("source")).containsOnly("CHECK_OCR");
        assertThat(rows).extracting(m -> m.get("source_page")).containsExactly(1, 2, 3);
        assertThat(rows).extracting(m -> m.get("status")).containsExactly("NEW", "NEW", "UNMATCHED");
        assertThat(rows.get(0).get("cheque_no")).isEqualTo("5521");
        assertThat(Double.parseDouble((String) rows.get(0).get("amount_conf"))).isGreaterThan(0.7);
        assertThat(rows.get(2).get("needs_manual_entry")).isEqualTo(true);
        assertThat(rows.get(2).get("low").toString()).contains("amount");
        // never auto approved
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payment WHERE status NOT IN ('NEW','UNMATCHED')", Integer.class)).isZero();
        // the same file again is caught by the file hash
        assertThat(upload("checks-again.pdf", pdf, "USD").getStatus()).isEqualTo("DUPLICATE");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payment", Integer.class)).isEqualTo(3);
    }

    // ---- safety limits and failures, no engine needed

    @Test
    void an_oversized_image_is_rejected_with_a_clear_message() throws Exception {
        BufferedImageBytes big = new BufferedImageBytes(7100, 7100);
        assertThatThrownBy(() -> parse(big.png(), "USD")).isInstanceOf(ParseException.class).hasMessageContaining("megapixels");
        assertThat(upload("huge.png", big.png(), "USD").getStatus()).isEqualTo("FAILED");
    }

    @Test
    void a_pdf_with_more_than_500_pages_is_rejected() {
        assertThatThrownBy(() -> parse(CheckImages.blankPdf(501), "USD")).isInstanceOf(ParseException.class)
                .hasMessageContaining("501 pages").hasMessageContaining("500");
    }

    @Test
    void an_encrypted_pdf_is_rejected() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (PDDocument doc = new PDDocument()) {
            doc.addPage(new PDPage());
            StandardProtectionPolicy policy = new StandardProtectionPolicy("owner-secret", "", new AccessPermission());
            policy.setEncryptionKeyLength(128);
            doc.protect(policy);
            doc.save(out);
        }
        assertThatThrownBy(() -> parse(out.toByteArray(), "USD")).isInstanceOf(ParseException.class)
                .hasMessageContaining("encrypted");
    }

    @Test
    void a_password_protected_pdf_is_rejected() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (PDDocument doc = new PDDocument()) {
            doc.addPage(new PDPage());
            StandardProtectionPolicy policy = new StandardProtectionPolicy("owner-secret", "user-secret", new AccessPermission());
            policy.setEncryptionKeyLength(128);
            doc.protect(policy);
            doc.save(out);
        }
        assertThatThrownBy(() -> parse(out.toByteArray(), "USD")).isInstanceOf(ParseException.class)
                .hasMessageContaining("password");
    }

    @Test
    void corrupt_bytes_give_a_parse_exception_never_a_raw_exception() {
        byte[] junkPdf = "%PDF-1.7\nthis is not a pdf at all".getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> parse(junkPdf, "USD")).isInstanceOf(ParseException.class).hasMessageContaining("PDF");
        assertThatThrownBy(() -> parse(new byte[] {1, 2, 3, 4, 5, 6}, "USD")).isInstanceOf(ParseException.class);
        byte[] png = CheckImages.png(CheckImages.us());
        byte[] half = java.util.Arrays.copyOf(png, png.length / 2);
        assertThatThrownBy(() -> parse(half, "USD")).isInstanceOf(ParseException.class).hasMessageContaining("corrupt");
        assertThatThrownBy(() -> parse(new byte[0], "USD")).isInstanceOf(ParseException.class);
    }

    @Test
    void a_truncated_pdf_names_the_failure_in_the_import() throws Exception {
        byte[] pdf = CheckImages.pdf(List.of(CheckImages.blank(), CheckImages.blank()));
        byte[] cut = java.util.Arrays.copyOf(pdf, pdf.length / 2);
        ImportFile f = upload("cut.pdf", cut, "USD");
        assertThat(f.getStatus()).isEqualTo("FAILED");
        assertThat(f.getMessage()).startsWith("[check-ocr]").doesNotContain("Exception").doesNotContain("\tat ");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payment", Integer.class)).isZero();
    }

    @Test
    void when_ocr_is_unavailable_the_plugin_still_supports_the_file_and_parse_says_why() {
        OcrService off = new OcrService(settings, "", 5) {
            @Override public String unavailableReason() { return "no tessdata folder with eng.traineddata was found"; }
        };
        CheckOcrPlugin p = new CheckOcrPlugin(off, extractor, settings);
        assertThat(p.supports(new FileSample("c.png", new byte[0]))).isTrue();
        assertThatThrownBy(() -> p.parse(new ByteArrayInputStream(CheckImages.png(CheckImages.us())), ParseContext.empty()))
                .isInstanceOf(ParseException.class)
                .hasMessage("OCR engine not available: no tessdata folder with eng.traineddata was found");
    }

    @Test
    void unavailable_ocr_fails_a_real_import_with_that_message_and_stores_nothing() throws Exception {
        // a language without data makes the real engine unavailable
        settings.apply(Map.of(SettingKey.OCR_LANGUAGE.name(), "xyz"), "test");
        try {
            ImportFile f = upload("check.png", CheckImages.png(CheckImages.us()), "USD");
            assertThat(f.getStatus()).isEqualTo("FAILED");
            assertThat(f.getMessage()).startsWith("[check-ocr] OCR engine not available: ").contains("xyz.traineddata")
                    .doesNotContain("/Users").doesNotContain("/opt").doesNotContain("Exception");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM payment", Integer.class)).isZero();
        } finally {
            settings.apply(Map.of(SettingKey.OCR_LANGUAGE.name(), SettingKey.OCR_LANGUAGE.defaultValue()), "test");
        }
    }

    // ---- time limits, no engine needed

    /** A service that needs no engine and answers every page with the given behaviour. */
    private OcrService stub(int[] calls, boolean timeout, long sleepMs) {
        return new OcrService(settings, "", 5) {
            @Override public String unavailableReason() { return null; }
            @Override public com.openreconcile.ingest.ocr.OcrResult recognize(java.awt.image.BufferedImage i)
                    throws com.openreconcile.ingest.ocr.OcrException {
                calls[0]++;
                if (sleepMs > 0) {
                    try {
                        Thread.sleep(sleepMs);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                if (timeout) throw new com.openreconcile.ingest.ocr.OcrException("OCR took longer than 60 seconds", true, null);
                return com.openreconcile.ingest.ocr.OcrResult.empty();
            }
        };
    }

    @Test
    void three_timeouts_in_a_row_fail_the_file_and_stop_calling_the_engine() {
        int[] calls = new int[1];
        CheckOcrPlugin p = new CheckOcrPlugin(stub(calls, true, 0), extractor, settings);
        assertThatThrownBy(() -> p.parse(new ByteArrayInputStream(CheckImages.blankPdf(50)), ParseContext.empty()))
                .isInstanceOf(ParseException.class).hasMessageContaining("3 pages in a row").hasMessageContaining("page 3");
        assertThat(calls[0]).isEqualTo(3);
    }

    @Test
    void a_slow_file_fails_when_its_ocr_time_budget_is_used_up() {
        int[] calls = new int[1];
        CheckOcrPlugin p = new CheckOcrPlugin(stub(calls, false, 30), extractor, settings);
        p.setFileBudgetMillis(100);
        assertThatThrownBy(() -> p.parse(new ByteArrayInputStream(CheckImages.blankPdf(100)), ParseContext.empty()))
                .isInstanceOf(ParseException.class).hasMessageContaining("time budget");
        assertThat(calls[0]).isLessThan(100);
    }

    @Test
    void an_isolated_timeout_only_makes_that_page_a_manual_entry() throws Exception {
        int[] calls = new int[1];
        OcrService flaky = new OcrService(settings, "", 5) {
            @Override public String unavailableReason() { return null; }
            @Override public com.openreconcile.ingest.ocr.OcrResult recognize(java.awt.image.BufferedImage i)
                    throws com.openreconcile.ingest.ocr.OcrException {
                if (++calls[0] % 2 == 1) throw new com.openreconcile.ingest.ocr.OcrException("OCR took longer than 60 seconds", true, null);
                return com.openreconcile.ingest.ocr.OcrResult.empty();
            }
        };
        ParseResult r = new CheckOcrPlugin(flaky, extractor, settings)
                .parse(new ByteArrayInputStream(CheckImages.blankPdf(6)), ParseContext.empty());
        assertThat(r.payments()).hasSize(6).allMatch(p -> "true".equals(p.attributes().get("ocr.manual_entry")));
    }

    // ---- embedded images in a PDF

    private byte[] pdfWithDeclaredImage(int declaredW, int declaredH, boolean insideForm) throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            var box = new org.apache.pdfbox.pdmodel.common.PDRectangle(100, 100);
            PDPage page = new PDPage(box);
            doc.addPage(page);
            var img = org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory.createFromImage(doc,
                    new java.awt.image.BufferedImage(10, 10, java.awt.image.BufferedImage.TYPE_INT_RGB));
            img.getCOSObject().setInt(org.apache.pdfbox.cos.COSName.WIDTH, declaredW);
            img.getCOSObject().setInt(org.apache.pdfbox.cos.COSName.HEIGHT, declaredH);
            if (insideForm) {
                var form = new org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream(doc);
                form.setBBox(box);
                form.setResources(new org.apache.pdfbox.pdmodel.PDResources());
                try (var fcs = new org.apache.pdfbox.pdmodel.PDPageContentStream(doc, form,
                        form.getStream().createOutputStream(org.apache.pdfbox.cos.COSName.FLATE_DECODE))) {
                    fcs.drawImage(img, 0, 0, 100, 100);
                }
                try (var cs = new org.apache.pdfbox.pdmodel.PDPageContentStream(doc, page)) {
                    cs.drawForm(form);
                }
            } else {
                try (var cs = new org.apache.pdfbox.pdmodel.PDPageContentStream(doc, page)) {
                    cs.drawImage(img, 0, 0, 100, 100);
                }
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    @Test
    void a_small_pdf_page_that_embeds_an_oversized_image_is_rejected_before_rendering() throws Exception {
        byte[] direct = pdfWithDeclaredImage(30_000, 30_000, false);
        assertThat(direct.length).isLessThan(20_000);
        assertThatThrownBy(() -> parse(direct, "USD")).isInstanceOf(ParseException.class)
                .hasMessageContaining("page 1").hasMessageContaining("too large");
        byte[] nested = pdfWithDeclaredImage(8_000, 8_000, true);   // 64 megapixels
        assertThatThrownBy(() -> parse(nested, "USD")).isInstanceOf(ParseException.class)
                .hasMessageContaining("page 1").hasMessageContaining("megapixels");
    }

    // ---- unreadable or missing date

    private static CheckImages.Spec undated() {
        return new CheckImages.Spec("Acme Trading Co", List.of("123 Main Street", "Springfield IL 62704"), "No. 5530",
                "", "Global Supplies Inc", "$410.00", "Four hundred ten and 00/100 Dollars", "Memo: Invoice 9001",
                "=021000021= 1234567890= 5530");
    }

    @Test
    void a_check_with_an_amount_but_no_date_is_a_manual_entry_with_a_clock_based_placeholder() throws Exception {
        needEngine();
        CheckOcrPlugin p = new CheckOcrPlugin(ocr, extractor, settings);
        p.setClock(java.time.Clock.fixed(java.time.Instant.parse("2025-10-20T23:30:00Z"), java.time.ZoneOffset.UTC));
        PaymentRecord r = p.parse(new ByteArrayInputStream(CheckImages.png(CheckImages.draw(undated()))),
                new ParseContext(Map.of("currency", "USD"))).payments().get(0);
        assertThat(r.amount()).isEqualByComparingTo("410.00");
        assertThat(r.date()).isEqualTo(LocalDate.of(2025, 10, 20));
        assertThat(r.direction()).isEqualTo(Direction.UNKNOWN);
        assertThat(r.attributes()).containsEntry("ocr.manual_entry", "true").containsEntry("ocr.low.date", "true")
                .doesNotContainKey("ocr.low.amount");
    }

    @Test
    void an_undated_check_is_stored_for_manual_entry_and_never_deduplicated() throws Exception {
        needEngine();
        byte[] a = CheckImages.png(CheckImages.draw(undated()));
        byte[] b = CheckImages.jpeg(CheckImages.draw(undated()));   // other bytes, same check
        assertThat(upload("a.png", a, "USD").getStatus()).isEqualTo("DONE");
        assertThat(upload("b.jpg", b, "USD").getStatus()).isEqualTo("DONE");
        var rows = jdbc.queryForList("SELECT status, proposable, needs_manual_entry, amount, ocr_confidence->'low' AS low FROM payment");
        assertThat(rows).hasSize(2);
        for (var row : rows) {
            assertThat(row.get("status")).isEqualTo("UNMATCHED");
            assertThat(row.get("proposable")).isEqualTo(false);
            assertThat(row.get("needs_manual_entry")).isEqualTo(true);
            assertThat((BigDecimal) row.get("amount")).isEqualByComparingTo("410.00");
            assertThat(row.get("low").toString()).contains("date");
        }
    }

    // ---- claiming files

    @Test
    void supports_pdf_and_image_files_by_extension_or_magic_bytes() {
        assertThat(plugin.fileTypes()).containsExactly(".pdf", ".png", ".jpg", ".jpeg", ".tif", ".tiff");
        for (String n : List.of("a.pdf", "a.PNG", "a.jpg", "a.jpeg", "a.tif", "a.tiff")) {
            assertThat(plugin.supports(new FileSample(n, new byte[0]))).as(n).isTrue();
        }
        assertThat(plugin.supports(new FileSample("noext", "%PDF-1.7".getBytes(StandardCharsets.US_ASCII)))).isTrue();
        assertThat(plugin.supports(new FileSample("noext", new byte[] {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10}))).isTrue();
        assertThat(plugin.supports(new FileSample("noext", new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0}))).isTrue();
        assertThat(plugin.supports(new FileSample("noext", new byte[] {'I', 'I', 42, 0}))).isTrue();
    }

    @Test
    void an_image_in_an_unsupported_format_is_not_claimed() throws Exception {
        assertThat(plugin.supports(new FileSample("check.gif", "GIF89a....".getBytes(StandardCharsets.US_ASCII)))).isFalse();
        assertThat(plugin.supports(new FileSample("check.bmp", "BM......".getBytes(StandardCharsets.US_ASCII)))).isFalse();
        assertThat(plugin.supports(new FileSample("check.webp", "RIFF....WEBP".getBytes(StandardCharsets.US_ASCII)))).isFalse();
        assertThat(registry.pick(new FileSample("check.gif", "GIF89a....".getBytes(StandardCharsets.US_ASCII)))).isEmpty();
        ImportFile f = upload("check.gif", "GIF89a.....".getBytes(StandardCharsets.US_ASCII), "USD");
        assertThat(f.getStatus()).isEqualTo("FAILED");
        assertThat(f.getMessage()).contains("no plugin supports");
    }

    @Test
    void the_plugin_is_registered_as_a_builtin() {
        assertThat(registry.list()).anyMatch(i -> i.id().equals("check-ocr") && i.builtin());
    }

    /** A blank binary PNG of the given size, tiny on disk and cheap in memory. */
    private record BufferedImageBytes(int w, int h) {
        byte[] png() throws Exception {
            var img = new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_BYTE_BINARY);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            javax.imageio.ImageIO.write(img, "png", out);
            return out.toByteArray();
        }
    }
}
