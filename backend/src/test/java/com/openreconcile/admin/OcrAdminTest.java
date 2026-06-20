package com.openreconcile.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.openreconcile.auth.Role;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;

/** The OCR route flag and the admin status endpoint. */
class OcrAdminTest extends AdminTestBase {
    @Autowired SettingsService settings;

    @BeforeEach
    @AfterEach
    void restoreOcrSettings() {
        settings.apply(Map.of(SettingKey.OCR_ENGINE.name(), SettingKey.OCR_ENGINE.defaultValue(),
                SettingKey.AI_AUDIT_ENABLED.name(), SettingKey.AI_AUDIT_ENABLED.defaultValue(),
                SettingKey.AI_AUDIT_MAX_RECORDS.name(), SettingKey.AI_AUDIT_MAX_RECORDS.defaultValue()), "test");
    }

    @Test
    void ocr_route_defaults_to_tesseract() throws Exception {
        assertThat(settings.get(SettingKey.OCR_ENGINE)).isEqualTo("TESSERACT");
        assertThat(SettingKey.OCR_ENGINE.validate("TESSERACT")).isNull();
        assertThat(SettingKey.OCR_ENGINE.validate("AI")).isNull();
        assertThat(SettingKey.OCR_ENGINE.validate("other")).contains("TESSERACT or AI");
    }

    @Test
    void admin_can_switch_the_ocr_route_and_the_change_is_audited() throws Exception {
        MockHttpSession admin = login("boss", Role.ADMIN);
        mvc.perform(put("/api/admin/settings").session(admin).header("X-Requested-With", "XMLHttpRequest")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"OCR_ENGINE\":\"AI\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.OCR_ENGINE").value("AI"));
        assertThat(settings.get(SettingKey.OCR_ENGINE)).isEqualTo("AI");
        assertThat(auditDetails("SETTING_CHANGED")).anyMatch(d -> d.contains("OCR_ENGINE") && d.contains("AI"));
    }

    @Test
    void invalid_ocr_route_is_rejected() throws Exception {
        MockHttpSession admin = login("boss", Role.ADMIN);
        mvc.perform(put("/api/admin/settings").session(admin).header("X-Requested-With", "XMLHttpRequest")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"OCR_ENGINE\":\"magic\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.OCR_ENGINE").exists());
        assertThat(settings.get(SettingKey.OCR_ENGINE)).isEqualTo("TESSERACT");
    }

    @Test
    void ai_audit_settings_are_validated() throws Exception {
        assertThat(SettingKey.AI_AUDIT_ENABLED.validate("true")).isNull();
        assertThat(SettingKey.AI_AUDIT_ENABLED.validate("false")).isNull();
        assertThat(SettingKey.AI_AUDIT_ENABLED.validate("yes")).contains("true or false");
        assertThat(SettingKey.AI_AUDIT_MAX_RECORDS.validate("1")).isNull();
        assertThat(SettingKey.AI_AUDIT_MAX_RECORDS.validate("500")).isNull();
        assertThat(SettingKey.AI_AUDIT_MAX_RECORDS.validate("0")).isNotNull();
        assertThat(SettingKey.AI_AUDIT_MAX_RECORDS.validate("501")).isNotNull();
    }

    @Test
    void admin_status_reports_selected_route_and_readiness() throws Exception {
        MockHttpSession admin = login("boss", Role.ADMIN);
        mvc.perform(get("/api/admin/ocr/status").session(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.selectedEngine").value("TESSERACT"))
                .andExpect(jsonPath("$.tesseractAvailable").isBoolean())
                .andExpect(jsonPath("$.aiConfigured").value(false))
                .andExpect(jsonPath("$.aiModel").exists());
    }

    @Test
    void reviewer_cannot_see_the_ocr_status_or_change_the_route() throws Exception {
        MockHttpSession reviewer = login("rita", Role.REVIEWER);
        mvc.perform(get("/api/admin/ocr/status").session(reviewer)).andExpect(status().isForbidden());
        mvc.perform(put("/api/admin/settings").session(reviewer).header("X-Requested-With", "XMLHttpRequest")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"OCR_ENGINE\":\"AI\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void anonymous_gets_401_on_the_ocr_status() throws Exception {
        mvc.perform(get("/api/admin/ocr/status")).andExpect(status().isUnauthorized());
    }
}
