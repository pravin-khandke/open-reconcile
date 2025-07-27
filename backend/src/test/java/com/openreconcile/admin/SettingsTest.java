package com.openreconcile.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.openreconcile.AbstractPostgresTest;
import com.openreconcile.auth.Role;
import com.openreconcile.auth.UserRepository;
import com.openreconcile.auth.UserService;
import com.openreconcile.domain.AuditLog;
import com.openreconcile.domain.AuditLogRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class SettingsTest extends AbstractPostgresTest {

    @Autowired MockMvc mvc;
    @Autowired UserService users;
    @Autowired UserRepository userRepo;
    @Autowired SettingsService settings;
    @Autowired AuditLogRepository audit;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM setting");
        audit.deleteAll();
        userRepo.deleteAll();
    }

    private MockHttpSession login(String user, Role role) throws Exception {
        users.create(user, "pw-" + user, role);
        MockHttpSession s = new MockHttpSession();
        mvc.perform(post("/api/login").session(s).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + user + "\",\"password\":\"pw-" + user + "\"}"))
                .andExpect(status().isOk());
        return s;
    }

    private org.springframework.test.web.servlet.ResultActions putJson(MockHttpSession s, String body)
            throws Exception {
        return mvc.perform(put("/api/admin/settings").session(s).header("X-Requested-With", "XMLHttpRequest")
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    @Test
    void defaults_returned_when_unset() throws Exception {
        assertThat(settings.get(SettingKey.AMOUNT_TOLERANCE)).isEqualTo("0.00");
        assertThat(settings.get(SettingKey.DATE_WINDOW_DAYS)).isEqualTo("30");
        assertThat(settings.get(SettingKey.MAX_SPLIT_INVOICES)).isEqualTo("6");
        assertThat(settings.get(SettingKey.CONFIDENCE_HIGH)).isEqualTo("0.90");
        assertThat(settings.get(SettingKey.CONFIDENCE_LOW)).isEqualTo("0.60");
        assertThat(settings.get(SettingKey.ENABLED_CURRENCIES)).isEqualTo("INR,USD");
        assertThat(settings.get(SettingKey.DEFAULT_CURRENCY)).isEqualTo("INR");
        assertThat(settings.get(SettingKey.INBOUND_PATH)).isEqualTo("/data/inbound");
        assertThat(settings.get(SettingKey.OUTBOUND_PATH)).isEqualTo("/data/outbound");
        assertThat(settings.get(SettingKey.PLUGIN_PATH)).isEqualTo("/data/plugins");
        assertThat(settings.get(SettingKey.INBOUND_POLL_SECONDS)).isEqualTo("30");
        assertThat(settings.get(SettingKey.OCR_LANGUAGE)).isEqualTo("eng");
        assertThat(settings.get(SettingKey.OCR_LOW_CONFIDENCE)).isEqualTo("0.70");
        assertThat(settings.get(SettingKey.RETENTION_DAYS)).isEqualTo("365");

        MockHttpSession admin = login("boss", Role.ADMIN);
        mvc.perform(get("/api/admin/settings").session(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.AMOUNT_TOLERANCE").value("0.00"))
                .andExpect(jsonPath("$.PLUGIN_PATH").value("/data/plugins"))
                .andExpect(jsonPath("$.length()").value(SettingKey.values().length));
    }

    @Test
    void set_persists_and_audits_user_and_time() throws Exception {
        Instant before = Instant.now().minusSeconds(5);
        MockHttpSession admin = login("boss", Role.ADMIN);
        putJson(admin, "{\"AMOUNT_TOLERANCE\":\"1.50\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.AMOUNT_TOLERANCE").value("1.50"));
        assertThat(settings.get(SettingKey.AMOUNT_TOLERANCE)).isEqualTo("1.50");

        List<AuditLog> rows = audit.findAll();
        assertThat(rows).hasSize(1);
        AuditLog row = rows.get(0);
        assertThat(row.getUserName()).isEqualTo("boss");
        assertThat(row.getAction()).isEqualTo("SETTING_CHANGED");
        assertThat(row.getEntity()).isEqualTo("setting");
        assertThat(row.getEntityId()).isEqualTo("AMOUNT_TOLERANCE");
        assertThat(row.getDetail()).contains("AMOUNT_TOLERANCE").contains("0.00").contains("1.50");
        assertThat(Duration.between(before, row.getAt()).abs()).isLessThan(Duration.ofMinutes(1));
        assertThat(row.getAt()).isAfter(before);
    }

    @Test
    void invalid_tolerance_rejected() throws Exception {
        MockHttpSession admin = login("boss", Role.ADMIN);
        putJson(admin, "{\"AMOUNT_TOLERANCE\":\"-1\"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.AMOUNT_TOLERANCE").exists());
        putJson(admin, "{\"AMOUNT_TOLERANCE\":\"abc\"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.AMOUNT_TOLERANCE").exists());
        assertThat(settings.get(SettingKey.AMOUNT_TOLERANCE)).isEqualTo("0.00");
        assertThat(audit.count()).isZero();
    }

    @Test
    void reviewer_cannot_change_settings() throws Exception {
        MockHttpSession rev = login("rev", Role.REVIEWER);
        putJson(rev, "{\"AMOUNT_TOLERANCE\":\"1.00\"}").andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/settings").session(rev)).andExpect(status().isForbidden());
        assertThat(settings.get(SettingKey.AMOUNT_TOLERANCE)).isEqualTo("0.00");
        assertThat(audit.count()).isZero();
    }

    @Test
    void anonymous_gets_401() throws Exception {
        mvc.perform(get("/api/admin/settings")).andExpect(status().isUnauthorized());
        mvc.perform(put("/api/admin/settings").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void validation_is_all_or_nothing() throws Exception {
        MockHttpSession admin = login("boss", Role.ADMIN);
        putJson(admin, "{\"DATE_WINDOW_DAYS\":\"45\",\"AMOUNT_TOLERANCE\":\"nope\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.AMOUNT_TOLERANCE").exists())
                .andExpect(jsonPath("$.errors.DATE_WINDOW_DAYS").doesNotExist());
        assertThat(settings.get(SettingKey.DATE_WINDOW_DAYS)).isEqualTo("30");
        assertThat(audit.count()).isZero();
    }

    @Test
    void unknown_key_rejected() throws Exception {
        MockHttpSession admin = login("boss", Role.ADMIN);
        putJson(admin, "{\"NOT_A_KEY\":\"x\"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.NOT_A_KEY").exists());
        assertThat(audit.count()).isZero();
    }

    @Test
    void confidence_low_above_high_rejected_on_effective_combination() throws Exception {
        MockHttpSession admin = login("boss", Role.ADMIN);
        // default high is 0.90, so low 0.95 alone is invalid
        putJson(admin, "{\"CONFIDENCE_LOW\":\"0.95\"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.CONFIDENCE_LOW").exists());
        // both together is fine
        putJson(admin, "{\"CONFIDENCE_LOW\":\"0.95\",\"CONFIDENCE_HIGH\":\"0.99\"}").andExpect(status().isOk());
        assertThat(audit.count()).isEqualTo(2);
    }

    @Test
    void default_currency_must_be_enabled() throws Exception {
        MockHttpSession admin = login("boss", Role.ADMIN);
        putJson(admin, "{\"DEFAULT_CURRENCY\":\"EUR\"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.DEFAULT_CURRENCY").exists());
        putJson(admin, "{\"ENABLED_CURRENCIES\":\"USD\"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.DEFAULT_CURRENCY").exists());
        putJson(admin, "{\"ENABLED_CURRENCIES\":\"EUR,USD\",\"DEFAULT_CURRENCY\":\"EUR\"}")
                .andExpect(status().isOk());
        assertThat(audit.count()).isEqualTo(2);
    }

    @Test
    void no_audit_row_for_unchanged_value() throws Exception {
        MockHttpSession admin = login("boss", Role.ADMIN);
        putJson(admin, "{\"DATE_WINDOW_DAYS\":\"30\"}").andExpect(status().isOk());
        assertThat(audit.count()).isZero();
        putJson(admin, "{\"DATE_WINDOW_DAYS\":\"31\"}").andExpect(status().isOk());
        putJson(admin, "{\"DATE_WINDOW_DAYS\":\"31\"}").andExpect(status().isOk());
        assertThat(audit.count()).isEqualTo(1);
    }

    @Test
    void path_with_nul_is_rejected_with_400_not_500() throws Exception {
        MockHttpSession admin = login("boss", Role.ADMIN);
        putJson(admin, "{\"DATE_WINDOW_DAYS\":\"45\",\"INBOUND_PATH\":\"/data/\\u0000x\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.INBOUND_PATH").exists())
                .andExpect(jsonPath("$.errors.DATE_WINDOW_DAYS").doesNotExist());
        assertThat(settings.get(SettingKey.DATE_WINDOW_DAYS)).isEqualTo("30");
        assertThat(settings.get(SettingKey.INBOUND_PATH)).isEqualTo("/data/inbound");
        assertThat(audit.count()).isZero();
    }

    @Test
    void path_with_newline_is_rejected() throws Exception {
        MockHttpSession admin = login("boss", Role.ADMIN);
        putJson(admin, "{\"OUTBOUND_PATH\":\"/data/a\\nb\"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.OUTBOUND_PATH").exists());
        assertThat(SettingKey.PLUGIN_PATH.validate("/x/\u007f")).isNotNull();
        assertThat(SettingKey.PLUGIN_PATH.validate("/x/\t")).isNotNull();
        assertThat(settings.get(SettingKey.OUTBOUND_PATH)).isEqualTo("/data/outbound");
        assertThat(audit.count()).isZero();
    }

    @Test
    void path_control_characters_rejected_even_at_the_edges_over_http() throws Exception {
        MockHttpSession admin = login("boss", Role.ADMIN);
        String[] bad = {"/data/\\u0000", "\\n/data", "/data/\\n", "/data/\\t", "/data/\\u001f", "/data/\\u007f",
                " /data", "/data "};
        for (String b : bad) {
            putJson(admin, "{\"PLUGIN_PATH\":\"" + b + "\"}").andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors.PLUGIN_PATH").exists());
        }
        assertThat(settings.get(SettingKey.PLUGIN_PATH)).isEqualTo("/data/plugins");
        assertThat(audit.count()).isZero();
    }

    @Test
    void path_with_interior_space_is_accepted_and_stored_verbatim() throws Exception {
        MockHttpSession admin = login("boss", Role.ADMIN);
        putJson(admin, "{\"PLUGIN_PATH\":\"/data/my plugins\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.PLUGIN_PATH").value("/data/my plugins"));
        assertThat(settings.get(SettingKey.PLUGIN_PATH)).isEqualTo("/data/my plugins");
    }

    @Test
    void non_json_content_type_gets_415() throws Exception {
        MockHttpSession admin = login("boss", Role.ADMIN);
        mvc.perform(put("/api/admin/settings").session(admin).header("X-Requested-With", "XMLHttpRequest")
                        .contentType(MediaType.TEXT_PLAIN).content("{\"DATE_WINDOW_DAYS\":\"45\"}"))
                .andExpect(status().isUnsupportedMediaType());
        assertThat(audit.count()).isZero();
    }

    @Test
    void per_key_rules() {
        assertThat(SettingKey.MAX_SPLIT_INVOICES.validate("10")).isNull();
        assertThat(SettingKey.MAX_SPLIT_INVOICES.validate("11")).isNotNull();
        assertThat(SettingKey.MAX_SPLIT_INVOICES.validate("0")).isNotNull();
        assertThat(SettingKey.DATE_WINDOW_DAYS.validate("0")).isNotNull();
        assertThat(SettingKey.CONFIDENCE_HIGH.validate("1.01")).isNotNull();
        assertThat(SettingKey.OCR_LOW_CONFIDENCE.validate("-0.1")).isNotNull();
        assertThat(SettingKey.ENABLED_CURRENCIES.validate("INR,INR")).isNotNull();
        assertThat(SettingKey.ENABLED_CURRENCIES.validate("inr")).isNotNull();
        assertThat(SettingKey.ENABLED_CURRENCIES.validate("XXQ")).isNotNull();
        assertThat(SettingKey.ENABLED_CURRENCIES.validate("")).isNotNull();
        assertThat(SettingKey.ENABLED_CURRENCIES.validate("JPY,CHF")).isNull();
        assertThat(SettingKey.INBOUND_PATH.validate("relative/dir")).isNotNull();
        assertThat(SettingKey.INBOUND_PATH.validate("/data/../etc")).isNotNull();
        assertThat(SettingKey.INBOUND_PATH.validate(" ")).isNotNull();
        assertThat(SettingKey.PLUGIN_PATH.validate("/opt/plugins")).isNull();
        assertThat(SettingKey.INBOUND_POLL_SECONDS.validate("4")).isNotNull();
        assertThat(SettingKey.INBOUND_POLL_SECONDS.validate("3601")).isNotNull();
        assertThat(SettingKey.INBOUND_POLL_SECONDS.validate("5")).isNull();
        assertThat(SettingKey.OCR_LANGUAGE.validate("eng+hin")).isNull();
        assertThat(SettingKey.OCR_LANGUAGE.validate("EN")).isNotNull();
        assertThat(SettingKey.RETENTION_DAYS.validate("0")).isNotNull();
        assertThat(SettingKey.RETENTION_DAYS.validate("1")).isNull();
    }
}
