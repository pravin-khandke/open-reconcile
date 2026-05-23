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
}
