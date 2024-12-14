package com.openreconcile.ingest.ocr;

import com.openreconcile.admin.SettingKey;
import com.openreconcile.admin.SettingsService;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import net.sourceforge.tess4j.ITesseract;
import net.sourceforge.tess4j.Tesseract;
import net.sourceforge.tess4j.Word;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Reads the text of one page image with Tesseract (through tess4j).
 *
 * <p>The page is grayscaled and thresholded first ({@link ImagePreprocessor}), then recognised in the language
 * of the setting {@code OCR_LANGUAGE}. Tesseract is not thread safe, so every call creates its own engine
 * and the engine is disposed by tess4j when the call ends. Tesseract has no native time limit, so the call
 * runs on a worker thread that is waited for at most {@code app.ocr.page-timeout-seconds}. A call that runs
 * out of time throws an {@link OcrException} with {@link OcrException#isTimeout()} set. The native call
 * cannot be interrupted, so its worker thread (a daemon) goes on until Tesseract returns, and its result is
 * dropped.
 *
 * <p>The tessdata folder is taken from the environment variable {@code TESSDATA_PREFIX}, then the property
 * {@code app.ocr.tessdata-path}, then the usual install folders. On macOS with Homebrew the native
 * libraries are looked up in {@code /opt/homebrew/lib} (added to {@code jna.library.path}). When the engine or
 * the language file is missing {@link #isAvailable()} is false and {@link #unavailableReason()} says why.
 */
@Component
public class OcrService {
    private static final Logger log = LoggerFactory.getLogger(OcrService.class);
    private static final List<String> TESSDATA_DIRS = List.of("/opt/homebrew/share/tessdata",
            "/usr/share/tesseract-ocr/5/tessdata", "/usr/share/tessdata", "/usr/local/share/tessdata");
    private static final int PAGE_SEG_MODE_SPARSE_TEXT = 11;
    private static final int RIL_WORD = 3;

    static {
        // Must be set before JNA loads the native library for the first time.
        File brew = new File("/opt/homebrew/lib");
        if (brew.isDirectory()) {
            String cur = System.getProperty("jna.library.path");
            if (cur == null || cur.isBlank()) System.setProperty("jna.library.path", brew.getPath());
            else if (!cur.contains(brew.getPath())) System.setProperty("jna.library.path", cur + File.pathSeparator + brew.getPath());
        }
    }

    private final SettingsService settings;
    private final String tessdataProperty;
    private final int timeoutSeconds;
    private volatile String probeResult;   // null = not probed, "" = available, else the reason
    private final Object probeLock = new Object();

    public OcrService(SettingsService settings, @Value("${app.ocr.tessdata-path:}") String tessdataProperty,
                      @Value("${app.ocr.page-timeout-seconds:60}") int timeoutSeconds) {
        this.settings = settings;
        this.tessdataProperty = tessdataProperty == null ? "" : tessdataProperty.trim();
        this.timeoutSeconds = Math.max(1, timeoutSeconds);
    }

    /** The language codes in use, for example {@code eng} or {@code eng+hin}. */
    String language() {
        return settings.get(SettingKey.OCR_LANGUAGE);
    }

    /** True when tess4j can load Tesseract and the language file for the configured language exists. */
    public boolean isAvailable() {
        return unavailableReason() == null;
    }

    /** Null when the engine is available, else a short reason that names no server path. */
    public String unavailableReason() {
        String lang = language();
        String key = lang;
        String cached = probeResult;
        if (cached != null && cached.startsWith(key + "|")) {
            String r = cached.substring(key.length() + 1);
            return r.isEmpty() ? null : r;
        }
        synchronized (probeLock) {
            String reason = probe(lang);
            probeResult = key + "|" + (reason == null ? "" : reason);
            return reason;
        }
    }

    private String probe(String lang) {
        Path dir = tessdataDir(lang);
        if (dir == null) {
            return "no tessdata folder with " + lang + ".traineddata was found "
                    + "(set TESSDATA_PREFIX or app.ocr.tessdata-path)";
        }
        try {
            BufferedImage blank = new BufferedImage(64, 64, BufferedImage.TYPE_BYTE_GRAY);
            engine(dir, lang).getWords(blank, RIL_WORD);
            return null;
        } catch (Throwable t) {
            if (t instanceof OutOfMemoryError) throw (OutOfMemoryError) t;
            log.warn("Tesseract could not be started: {}", t.toString());
            return "the Tesseract library could not be loaded (" + t.getClass().getSimpleName() + ")";
        }
    }

    /** The first tessdata folder that holds every language file, or null. */
    private Path tessdataDir(String lang) {
        List<String> candidates = new ArrayList<>();
        String env = System.getenv("TESSDATA_PREFIX");
        if (env != null && !env.isBlank()) {
            candidates.add(env);
            candidates.add(env + File.separator + "tessdata");
        }
        if (!tessdataProperty.isEmpty()) candidates.add(tessdataProperty);
        candidates.addAll(TESSDATA_DIRS);
        for (String c : candidates) {
            Path p = Path.of(c);
            boolean all = true;
            for (String l : lang.split("\\+")) {
                if (!Files.isRegularFile(p.resolve(l + ".traineddata"))) all = false;
            }
            if (all) return p;
        }
        return null;
    }

    private static ITesseract engine(Path tessdata, String lang) {
        Tesseract t = new Tesseract();
        t.setDatapath(tessdata.toString());
        t.setLanguage(lang);
        t.setOcrEngineMode(1);   // LSTM
        t.setPageSegMode(PAGE_SEG_MODE_SPARSE_TEXT);
        t.setVariable("user_defined_dpi", "300");
        return t;
    }

    /** One engine call. A test replaces it to simulate a slow engine. */
    List<Word> runEngine(Path tessdata, String lang, BufferedImage image) {
        return engine(tessdata, lang).getWords(image, RIL_WORD);
    }

    /** Reads an image file (PNG, JPEG, TIFF and so on). Oversized or corrupt images throw {@link OcrException}. */
    public OcrResult recognize(byte[] imageBytes) throws OcrException {
        return recognize(PageImages.read(imageBytes, "the image"));
    }

    public OcrResult recognize(BufferedImage image) throws OcrException {
        String reason = unavailableReason();
        if (reason != null) throw new OcrException("OCR engine not available: " + reason);
        String lang = language();
        Path dir = tessdataDir(lang);
        if (dir == null) throw new OcrException("OCR engine not available: no tessdata for " + lang);
        PageImages.checkSize(image.getWidth(), image.getHeight(), "the page image");
        BufferedImage prepared = ImagePreprocessor.prepare(image);

        ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "ocr-page");
            t.setDaemon(true);
            return t;
        });
        try {
            Future<List<Word>> f = worker.submit(() -> runEngine(dir, lang, prepared));
            List<Word> raw;
            try {
                raw = f.get(timeoutSeconds, TimeUnit.SECONDS);
            } catch (TimeoutException e) {
                f.cancel(true);
                throw new OcrException("OCR took longer than " + timeoutSeconds + " seconds", true, e);
            } catch (InterruptedException e) {
                f.cancel(true);
                Thread.currentThread().interrupt();
                throw new OcrException("OCR was interrupted");
            } catch (ExecutionException e) {
                throw new OcrException("OCR failed on this page: " + e.getCause().getClass().getSimpleName(), false, e.getCause());
            }
            List<OcrWord> words = new ArrayList<>();
            for (Word w : raw) {
                String text = w.getText() == null ? "" : w.getText().trim();
                if (text.isEmpty()) continue;
                var b = w.getBoundingBox();
                double conf = w.getConfidence() < 0 ? 0 : w.getConfidence() / 100.0;
                words.add(new OcrWord(text, conf, b.x, b.y, b.width, b.height));
            }
            return OcrResult.ofWords(words);
        } finally {
            worker.shutdownNow();
        }
    }
}
