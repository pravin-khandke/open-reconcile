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
}
