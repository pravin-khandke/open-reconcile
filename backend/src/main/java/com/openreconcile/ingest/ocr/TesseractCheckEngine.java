package com.openreconcile.ingest.ocr;

import java.awt.image.BufferedImage;
import org.springframework.stereotype.Component;

/**
 * The local OCR route: Tesseract reads the page into words and {@link CheckExtractor} turns those
 * words into check fields. It has no per page service cost.
 */
@Component
public class TesseractCheckEngine implements CheckOcrEngine {
    public static final String ID = "TESSERACT";

    private final OcrService ocr;
    private final CheckExtractor extractor;

    public TesseractCheckEngine(OcrService ocr, CheckExtractor extractor) {
        this.ocr = ocr;
        this.extractor = extractor;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String unavailableReason() {
        return ocr.unavailableReason();
    }

    @Override
    public CheckReadResult read(BufferedImage image, ExtractionHints hints) throws OcrException {
        OcrResult result = ocr.recognize(image);
        return new CheckReadResult(extractor.extract(result, hints), extractor.memo(result));
    }
}
