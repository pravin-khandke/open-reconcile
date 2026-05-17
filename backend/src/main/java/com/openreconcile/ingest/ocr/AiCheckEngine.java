package com.openreconcile.ingest.ocr;

import com.openreconcile.ai.AiAvailability;
import com.openreconcile.ai.AiCallException;
import com.openreconcile.ai.SpringAiGateway;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import javax.imageio.ImageIO;
import org.springframework.stereotype.Component;

/**
 * The AI OCR route. The page image is sent to the vision model configured for Spring AI with
 * {@link AiCheckPrompt}; the JSON answer is parsed and validated by {@link AiCheckParser}. The
 * operator chooses this route with the {@code OCR_ENGINE} setting and pays the provider per page;
 * the local route stays available and costs nothing per page.
 */
@Component
public class AiCheckEngine implements CheckOcrEngine {
    public static final String ID = "AI";
    private static final String IMAGE_MIME = "image/png";

    private final AiAvailability availability;
    private final SpringAiGateway gateway;

    public AiCheckEngine(AiAvailability availability, SpringAiGateway gateway) {
        this.availability = availability;
        this.gateway = gateway;
    }

    public String model() {
        return availability.model();
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String unavailableReason() {
        return availability.unavailableReason();
    }

    @Override
    public CheckReadResult read(BufferedImage image, ExtractionHints hints) throws OcrException {
        String reason = unavailableReason();
        if (reason != null) throw new OcrException("OCR engine not available: " + reason);
        byte[] png = png(image);
        String answer;
        try {
            answer = gateway.completeWithImage(AiCheckPrompt.SYSTEM, AiCheckPrompt.user(hints), png, IMAGE_MIME);
        } catch (AiCallException e) {
            throw new OcrException("AI OCR failed: " + e.getMessage(), false, e);
        }
        return AiCheckParser.parse(answer, hints);
    }

    private static byte[] png(BufferedImage image) throws OcrException {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (!ImageIO.write(image, "png", out)) throw new IOException("no PNG writer");
            return out.toByteArray();
        } catch (IOException | RuntimeException e) {
            throw new OcrException("the page image could not be prepared for AI OCR", false, e);
        }
    }
}
