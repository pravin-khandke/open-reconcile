package com.openreconcile.ingest.ocr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.openreconcile.admin.SettingKey;
import com.openreconcile.admin.SettingsService;
import java.awt.image.BufferedImage;
import java.util.Map;
import org.junit.jupiter.api.Test;

class OcrRouterTest {
    private final SettingsService settings = mock(SettingsService.class);
}
