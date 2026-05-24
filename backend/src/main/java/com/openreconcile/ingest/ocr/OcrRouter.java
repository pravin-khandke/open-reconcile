package com.openreconcile.ingest.ocr;

import com.openreconcile.admin.SettingKey;
import com.openreconcile.admin.SettingsService;
import java.awt.image.BufferedImage;
import java.util.EnumMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Chooses the OCR route for each file from the {@code OCR_ENGINE} setting. A missing AI configuration
 * never stops the application or the local route: it only makes a file sent to the AI route fail with
 * a clear "not configured" message until an admin switches the setting back or supplies the key.
 */
@Component
public class OcrRouter {
    private final SettingsService settings;
    private final Map<OcrEngine, CheckOcrEngine> engines = new EnumMap<>(OcrEngine.class);

    @Autowired
    public OcrRouter(SettingsService settings, TesseractCheckEngine tesseract, AiCheckEngine ai) {
        this(settings, Map.of(OcrEngine.TESSERACT, tesseract, OcrEngine.AI, ai));
    }

    /** Test seam: a router with only some routes present. A missing route reports itself unavailable. */
    public OcrRouter(SettingsService settings, Map<OcrEngine, CheckOcrEngine> engines) {
        this.settings = settings;
        this.engines.putAll(engines);
    }

    /** The route selected now. An unknown stored value falls back to the local Tesseract route. */
    public OcrEngine selected() {
        OcrEngine e = OcrEngine.parse(settings.get(SettingKey.OCR_ENGINE));
        return e == null ? OcrEngine.TESSERACT : e;
    }

    /** The engine that would read the next file. */
    public CheckOcrEngine engine() {
        OcrEngine selected = selected();
        CheckOcrEngine engine = engines.get(selected);
        if (engine == null) {
            return new MissingEngine(selected.name());
        }
        return engine;
    }

    /** Null when the selected route is ready, otherwise a reason safe for the user. */
    public String unavailableReason() {
        return engine().unavailableReason();
    }

    /** Reads a page through the selected route. */
    public CheckReadResult read(BufferedImage image, ExtractionHints hints) throws OcrException {
        return engine().read(image, hints);
    }

    /** Status for the admin screen. Probing Tesseract happens only here and when a check is read. */
    public OcrRouteStatus status() {
        CheckOcrEngine t = engines.get(OcrEngine.TESSERACT);
        CheckOcrEngine a = engines.get(OcrEngine.AI);
        String tReason = t == null ? "the Tesseract route is not installed" : t.unavailableReason();
        String aReason = a == null ? "the AI OCR route is not installed" : a.unavailableReason();
        return new OcrRouteStatus(selected().name(), tReason == null, tReason, aReason == null, aReason,
                a instanceof AiCheckEngine ai ? ai.model() : null);
    }

    private static final class MissingEngine implements CheckOcrEngine {
        private final String id;

        MissingEngine(String id) {
            this.id = id;
        }

        @Override public String id() { return id; }
        @Override public String unavailableReason() { return "the " + id + " OCR route is not available"; }
        @Override public CheckReadResult read(BufferedImage image, ExtractionHints hints) throws OcrException {
            throw new OcrException("OCR engine not available: " + unavailableReason());
        }
    }
}
