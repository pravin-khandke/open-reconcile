package com.openreconcile.admin;

import java.util.Map;

public class SettingsValidationException extends RuntimeException {
    private final transient Map<String, String> errors;

    public SettingsValidationException(Map<String, String> errors) {
        super("invalid settings: " + errors);
        this.errors = errors;
    }

    public Map<String, String> getErrors() {
        return errors;
    }
}
