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
    /** Extra time a worker gets beyond the page limit to notice the cancel before it is counted as orphaned. */
    private volatile long graceMillis = 5_000;
    private static final java.util.concurrent.atomic.AtomicInteger ORPHANS = new java.util.concurrent.atomic.AtomicInteger();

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
    private volatile long timeoutMillis;
    private volatile String probeResult;   // null = not probed, "" = available, else the reason
    private final Object probeLock = new Object();

    public OcrService(SettingsService settings, @Value("${app.ocr.tessdata-path:}") String tessdataProperty,
                      @Value("${app.ocr.page-timeout-seconds:60}") int timeoutSeconds) {
        this.settings = settings;
        this.tessdataProperty = tessdataProperty == null ? "" : tessdataProperty.trim();
        this.timeoutMillis = Math.max(1, timeoutSeconds) * 1000L;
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
            runEngine(dir, lang, ImagePreprocessor.prepare(blank), 30_000);
            return null;
        } catch (Throwable t) {
            if (t instanceof OutOfMemoryError) throw (OutOfMemoryError) t;
            log.warn("Tesseract could not be started: {}", t.toString());
            return "the Tesseract library could not be loaded (" + t.getClass().getSimpleName() + ")";
        }
    }

    /** The first tessdata folder that holds every language file, or null. */
    Path tessdataDir(String lang) {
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

    /**
     * One engine call. It must stop by itself within {@code timeoutMillis} (the native engine does, through its
     * cancel callback). A test replaces it to simulate a slow or stuck engine.
     */
    List<OcrWord> runEngine(Path tessdata, String lang, BufferedImage gray, long timeoutMillis) throws OcrException {
        return NativeEngine.read(tessdata, lang, gray, timeoutMillis);
    }

    /** Shortens the page time limit and the grace period, for tests. */
    void setTimeoutMillis(long millis, long graceMillis) {
        this.timeoutMillis = millis;
        this.graceMillis = graceMillis;
    }

    /** Number of timed out calls whose worker thread has not finished yet. */
    static int orphanedWorkers() {
        return ORPHANS.get();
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
        if (ORPHANS.get() > 0) {
            // an earlier call is still stuck in the native engine: do not start another one beside it
            throw new OcrException("a previous OCR call is still running, this page was not read", true, null);
        }
        BufferedImage prepared;
        try {
            prepared = ImagePreprocessor.prepare(image);
        } catch (OutOfMemoryError e) {
            throw new OcrException("the page image is too large to process", false, e);
        }
        long limit = timeoutMillis;

        java.util.concurrent.atomic.AtomicBoolean abandoned = new java.util.concurrent.atomic.AtomicBoolean();
        ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "ocr-page");
            t.setDaemon(true);
            return t;
        });
        try {
            Future<List<OcrWord>> f = worker.submit(() -> {
                try {
                    return runEngine(dir, lang, prepared, limit);
                } finally {
                    if (abandoned.compareAndSet(true, false)) ORPHANS.decrementAndGet();
                }
            });
            List<OcrWord> words;
            try {
                words = f.get(limit + graceMillis, TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                // The engine ignored its own deadline. Count it so no further page is started until it ends.
                ORPHANS.incrementAndGet();
                abandoned.set(true);
                if (f.isDone() && abandoned.compareAndSet(true, false)) ORPHANS.decrementAndGet();
                f.cancel(true);
                throw new OcrException("OCR took longer than " + Math.max(1, limit / 1000) + " seconds", true, e);
            } catch (InterruptedException e) {
                f.cancel(true);
                Thread.currentThread().interrupt();
                throw new OcrException("OCR was interrupted");
            } catch (ExecutionException e) {
                if (e.getCause() instanceof OcrException oe) throw oe;
                throw new OcrException("OCR failed on this page: " + e.getCause().getClass().getSimpleName(), false, e.getCause());
            }
            return OcrResult.ofWords(words);
        } finally {
            worker.shutdown();
        }
    }
}
