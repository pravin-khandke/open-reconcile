package com.openreconcile.audit;

import org.springframework.http.HttpStatus;

/** A refused audit or history request with a safe user-facing message. */
public class AuditException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    private final HttpStatus status;
    private final String code;

    public AuditException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }

    public static AuditException badRequest(String message) {
        return new AuditException(HttpStatus.BAD_REQUEST, "BAD_REQUEST", message);
    }

    public static AuditException notFound(String message) {
        return new AuditException(HttpStatus.NOT_FOUND, "NOT_FOUND", message);
    }

    public static AuditException conflict(String code, String message) {
        return new AuditException(HttpStatus.CONFLICT, code, message);
    }
}
