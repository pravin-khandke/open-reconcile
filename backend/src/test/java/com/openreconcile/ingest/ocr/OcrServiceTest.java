package com.openreconcile.ingest.ocr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.openreconcile.AbstractPostgresTest;
import com.openreconcile.admin.SettingKey;
import com.openreconcile.admin.SettingsService;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.Map;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class OcrServiceTest extends AbstractPostgresTest {
    @Autowired OcrService ocr;
    @Autowired SettingsService settings;

    private void needEngine() {
        Assumptions.assumeTrue(ocr.isAvailable(), "Tesseract is not installed: " + ocr.unavailableReason());
    }

    @Test
    void reads_the_words_of_a_check_image_with_positions_and_confidence() throws Exception {
        needEngine();
        OcrResult r = ocr.recognize(CheckImages.png(CheckImages.us()));
        assertThat(r.words()).extracting(OcrWord::text).contains("Acme", "5521", "$1,250.00");
        assertThat(r.meanConfidence()).isBetween(0.5, 1.0);
        OcrWord amount = r.words().stream().filter(w -> w.text().equals("$1,250.00")).findFirst().orElseThrow();
        assertThat(amount.x()).isGreaterThan(1300);
        assertThat(amount.confidence()).isBetween(0.5, 1.0);
        assertThat(r.text()).contains("Pay to the order of");
    }

    @Test
    void a_blank_page_has_no_words() throws Exception {
        needEngine();
        OcrResult r = ocr.recognize(CheckImages.blank());
        assertThat(r.words()).isEmpty();
        assertThat(r.meanConfidence()).isZero();
    }

    @Test
    void a_missing_language_file_makes_the_engine_unavailable_with_a_clear_reason() {
        settings.apply(Map.of(SettingKey.OCR_LANGUAGE.name(), "xyz"), "test");
        try {
            assertThat(ocr.isAvailable()).isFalse();
            assertThat(ocr.unavailableReason()).contains("xyz.traineddata");
            assertThatThrownBy(() -> ocr.recognize(CheckImages.blank()))
                    .isInstanceOf(OcrException.class).hasMessageStartingWith("OCR engine not available");
        } finally {
            settings.apply(Map.of(SettingKey.OCR_LANGUAGE.name(), SettingKey.OCR_LANGUAGE.defaultValue()), "test");
        }
    }

    @Test
    void corrupt_bytes_are_an_ocr_exception_not_a_crash() {
        assertThatThrownBy(() -> ocr.recognize(new byte[] {1, 2, 3, 4})).isInstanceOf(OcrException.class);
        byte[] truncated = CheckImages.png(CheckImages.us());
        byte[] half = java.util.Arrays.copyOf(truncated, truncated.length / 2);
        assertThatThrownBy(() -> ocr.recognize(half)).isInstanceOf(OcrException.class).hasMessageContaining("corrupt");
    }

    private static byte[] binaryPng(int w, int h) throws Exception {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_BINARY);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    @Test
    void an_image_above_50_megapixels_is_refused_before_it_is_decoded() throws Exception {
        byte[] big = binaryPng(7100, 7100);   // 50.4 megapixels, a few KB as PNG
        assertThatThrownBy(() -> ocr.recognize(big)).isInstanceOf(OcrException.class)
                .hasMessageContaining("megapixels");
        byte[] wide = binaryPng(25_001, 8);
        assertThatThrownBy(() -> ocr.recognize(wide)).isInstanceOf(OcrException.class)
                .hasMessageContaining("pixels on a side");
    }

    @Test
    void an_image_just_inside_the_limits_is_accepted_by_the_size_check() throws Exception {
        byte[] ok = binaryPng(7000, 7000);   // 49 megapixels
        assertThat(PageImages.read(ok, "the image").getWidth()).isEqualTo(7000);
    }

    @Test
    void preprocessing_gives_pure_black_and_white_and_handles_transparency() {
        BufferedImage gray = new BufferedImage(40, 40, BufferedImage.TYPE_INT_ARGB);   // fully transparent
        BufferedImage out = ImagePreprocessor.prepare(gray);
        assertThat(out.getType()).isEqualTo(BufferedImage.TYPE_BYTE_GRAY);
        assertThat(out.getRaster().getSample(5, 5, 0)).isEqualTo(255);

        BufferedImage pale = CheckImages.lowContrast();
        BufferedImage bw = ImagePreprocessor.prepare(pale);
        for (int x = 0; x < bw.getWidth(); x += 97) {
            for (int y = 0; y < bw.getHeight(); y += 89) {
                assertThat(bw.getRaster().getSample(x, y, 0)).isIn(0, 255);
            }
        }
    }

    /** An OcrService that needs no engine: it reports itself available and runs the given fake engine. */
    private OcrService fake(long timeoutMs, long graceMs, java.util.function.Supplier<java.util.List<OcrWord>> engine) {
        OcrService s = new OcrService(settings, "", 1) {
            @Override public String unavailableReason() { return null; }
            @Override java.nio.file.Path tessdataDir(String lang) { return java.nio.file.Path.of("."); }
            @Override java.util.List<OcrWord> runEngine(java.nio.file.Path d, String l, BufferedImage i, long t) {
                return engine.get();
            }
        };
        s.setTimeoutMillis(timeoutMs, graceMs);
        return s;
    }

    private static long liveOcrThreads() {
        return Thread.getAllStackTraces().keySet().stream().filter(t -> t.getName().equals("ocr-page") && t.isAlive()).count();
    }

    @Test
    void a_timeout_is_reported_as_a_timeout_without_needing_the_engine() {
        OcrService slow = fake(100, 100, () -> {
            try {
                Thread.sleep(1500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return java.util.List.of();
        });
        assertThatThrownBy(() -> slow.recognize(CheckImages.blank())).isInstanceOfSatisfying(OcrException.class,
                e -> assertThat(e.isTimeout()).isTrue());
    }

    @Test
    void repeated_timeouts_of_a_stuck_engine_do_not_pile_up_threads() throws Exception {
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        // an engine that ignores its deadline and cannot be interrupted, like a stuck native call
        OcrService stuck = fake(50, 50, () -> {
            while (true) {
                try {
                    if (release.await(10, java.util.concurrent.TimeUnit.SECONDS)) return java.util.List.of();
                } catch (InterruptedException ignored) {
                    // keep going: native code does not see interrupts
                }
            }
        });
        long before = liveOcrThreads();
        try {
            for (int i = 0; i < 20; i++) {
                assertThatThrownBy(() -> stuck.recognize(CheckImages.blank())).isInstanceOfSatisfying(OcrException.class,
                        e -> assertThat(e.isTimeout()).isTrue());
            }
            assertThat(liveOcrThreads() - before).isLessThanOrEqualTo(1);
            assertThat(OcrService.orphanedWorkers()).isEqualTo(1);
        } finally {
            release.countDown();
        }
        long end = System.currentTimeMillis() + 5000;
        while ((OcrService.orphanedWorkers() > 0 || liveOcrThreads() > before) && System.currentTimeMillis() < end) Thread.sleep(20);
        assertThat(OcrService.orphanedWorkers()).isZero();
        assertThat(liveOcrThreads()).isEqualTo(before);
    }

    @Test
    void the_native_engine_really_stops_when_its_deadline_passes() throws Exception {
        needEngine();
        OcrService quick = new OcrService(settings, "", 1);
        quick.setTimeoutMillis(1, 5000);
        long start = System.nanoTime();
        assertThatThrownBy(() -> quick.recognize(CheckImages.us())).isInstanceOfSatisfying(OcrException.class,
                e -> assertThat(e.isTimeout()).isTrue());
        assertThat((System.nanoTime() - start) / 1_000_000).isLessThan(4000);
        assertThat(OcrService.orphanedWorkers()).isZero();
        // and the same service still reads normally with a normal limit
        quick.setTimeoutMillis(60_000, 5000);
        assertThat(quick.recognize(CheckImages.us()).words()).isNotEmpty();
    }
}
