package com.openreconcile.admin;

import java.util.LinkedHashMap;
import java.util.Map;

/** A refused admin request: an HTTP status, a stable code, a message and optionally field level errors. */
public class AdminException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    private final int status;
    private final String code;
    private final Map<String, String> errors;

    public AdminException(int status, String code, String message, Map<String, String> errors) {
        super(message);
        this.status = status;
        this.code = code;
        this.errors = errors == null ? Map.of() : new LinkedHashMap<>(errors);
    }

    public AdminException(int status, String code, String message) {
        this(status, code, message, null);
    }

    public static AdminException invalid(Map<String, String> errors) {
        return new AdminException(400, "INVALID", "validation failed", errors);
    }

    public static AdminException notFound(String what) {
        return new AdminException(404, "NOT_FOUND", what + " not found");
    }

    public static AdminException conflict(String code, String message) {
        return new AdminException(409, code, message);
    }

    public int status() { return status; }
    public String code() { return code; }
    public Map<String, String> errors() { return errors; }
}
