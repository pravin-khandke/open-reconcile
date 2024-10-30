package com.openreconcile.admin;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SettingsService {
    private final SettingRepository repo;
    private final AuditService audit;

    public SettingsService(SettingRepository repo, AuditService audit) {
        this.repo = repo;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public String get(SettingKey key) {
        return repo.findById(key.name()).map(Setting::getValue).orElse(key.defaultValue());
    }

    public BigDecimal getDecimal(SettingKey key) {
        return new BigDecimal(get(key));
    }

    public int getInt(SettingKey key) {
        return Integer.parseInt(get(key));
    }

    @Transactional(readOnly = true)
    public Map<String, String> all() {
        Map<String, String> out = new LinkedHashMap<>();
        for (SettingKey k : SettingKey.values()) out.put(k.name(), get(k));
        return out;
    }

    @Transactional
    public void set(SettingKey key, String value, String userName) {
        apply(Map.of(key.name(), value), userName);
    }

    /**
     * Validates every entry first (including cross-key rules on the effective combination), then
     * writes. Throws SettingsValidationException without writing anything if any entry is invalid.
     * One audit row per key whose value actually changed.
     */
    @Transactional
    public Map<String, String> apply(Map<String, String> changes, String userName) {
        Map<String, String> errors = new LinkedHashMap<>();
        Map<String, String> effective = all();
        Map<SettingKey, String> parsed = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : changes.entrySet()) {
            SettingKey key = lookup(e.getKey());
            if (key == null) {
                errors.put(e.getKey(), "unknown setting");
                continue;
            }
            // Path keys are validated on the raw value: trim() would hide leading/trailing control chars.
            String value = e.getValue() == null || key.isPath() ? e.getValue() : e.getValue().trim();
            String err = key.validate(value);
            if (err != null) {
                errors.put(key.name(), err);
            } else {
                parsed.put(key, value);
                effective.put(key.name(), value);
            }
        }
        crossChecks(parsed, effective, errors);
        if (!errors.isEmpty()) throw new SettingsValidationException(errors);

        for (Map.Entry<SettingKey, String> e : parsed.entrySet()) {
            String old = get(e.getKey());
            if (old.equals(e.getValue())) continue;
            Setting row = repo.findById(e.getKey().name()).orElse(null);
            if (row == null) repo.save(new Setting(e.getKey().name(), e.getValue(), userName));
            else row.update(e.getValue(), userName);
            audit.record(userName, "SETTING_CHANGED", "setting", e.getKey().name(),
                    "key=" + e.getKey().name() + " old=" + old + " new=" + e.getValue());
        }
        return all();
    }

    private static void crossChecks(Map<SettingKey, String> parsed, Map<String, String> eff,
                                    Map<String, String> errors) {
        boolean confTouched = parsed.containsKey(SettingKey.CONFIDENCE_LOW)
                || parsed.containsKey(SettingKey.CONFIDENCE_HIGH);
        if (confTouched && !errors.containsKey("CONFIDENCE_LOW") && !errors.containsKey("CONFIDENCE_HIGH")) {
            if (new BigDecimal(eff.get("CONFIDENCE_LOW")).compareTo(new BigDecimal(eff.get("CONFIDENCE_HIGH"))) > 0) {
                String where = parsed.containsKey(SettingKey.CONFIDENCE_LOW) ? "CONFIDENCE_LOW" : "CONFIDENCE_HIGH";
                errors.put(where, "CONFIDENCE_LOW must not exceed CONFIDENCE_HIGH");
            }
        }
        boolean curTouched = parsed.containsKey(SettingKey.ENABLED_CURRENCIES)
                || parsed.containsKey(SettingKey.DEFAULT_CURRENCY);
        if (curTouched && !errors.containsKey("ENABLED_CURRENCIES") && !errors.containsKey("DEFAULT_CURRENCY")) {
            Set<String> enabled = SettingKey.parseCurrencies(eff.get("ENABLED_CURRENCIES"));
            if (!enabled.contains(eff.get("DEFAULT_CURRENCY"))) {
                errors.put("DEFAULT_CURRENCY", "must be one of the enabled currencies " + enabled);
            }
        }
    }

    private static SettingKey lookup(String name) {
        try {
            return SettingKey.valueOf(name);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
