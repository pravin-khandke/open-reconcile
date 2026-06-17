package com.openreconcile.ingest;

import com.openreconcile.AbstractPostgresTest;
import com.openreconcile.admin.SettingKey;
import com.openreconcile.admin.SettingsService;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Clears the import related tables and restores the settings these tests change. */
public abstract class IngestTestBase extends AbstractPostgresTest {
    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected SettingsService settings;

    @BeforeEach
    void cleanTables() {
        jdbc.update("DELETE FROM allocation");
        jdbc.update("DELETE FROM proposal");
        jdbc.update("DELETE FROM payment");
        jdbc.update("DELETE FROM invoice");
        jdbc.update("DELETE FROM customer");
        jdbc.update("DELETE FROM import_file");
        jdbc.update("DELETE FROM audit_log WHERE action = 'IMPORT_SUBMITTED'");
        jdbc.update("DELETE FROM input_profile");
    }

    @AfterEach
    void restoreSettings() {
        settings.apply(Map.of(
                SettingKey.ENABLED_CURRENCIES.name(), SettingKey.ENABLED_CURRENCIES.defaultValue(),
                SettingKey.DEFAULT_CURRENCY.name(), SettingKey.DEFAULT_CURRENCY.defaultValue(),
                SettingKey.INBOUND_PATH.name(), SettingKey.INBOUND_PATH.defaultValue(),
                SettingKey.INBOUND_POLL_SECONDS.name(), SettingKey.INBOUND_POLL_SECONDS.defaultValue(),
                SettingKey.OCR_ENGINE.name(), SettingKey.OCR_ENGINE.defaultValue(),
                SettingKey.AI_AUDIT_ENABLED.name(), SettingKey.AI_AUDIT_ENABLED.defaultValue(),
                SettingKey.AI_AUDIT_MAX_RECORDS.name(), SettingKey.AI_AUDIT_MAX_RECORDS.defaultValue(),
                SettingKey.RETENTION_DAYS.name(), SettingKey.RETENTION_DAYS.defaultValue()), "test");
    }
}
