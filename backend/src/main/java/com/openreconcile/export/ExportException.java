package com.openreconcile.export;

/** An export that was refused or failed. The status becomes the HTTP status and the message never has a server path. */
public class ExportException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    private final int status;
    private final String code;

    public ExportException(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public ExportException(int status, String code, String message, Throwable cause) {
        super(message, cause);
        this.status = status;
        this.code = code;
    }

    public static ExportException badRequest(String message) { return new ExportException(400, "INVALID", message); }

    public static ExportException notFound(String message) { return new ExportException(404, "NOT_FOUND", message); }

    public static ExportException unprocessable(String code, String message) { return new ExportException(422, code, message); }

    public static ExportException failed(String message, Throwable cause) { return new ExportException(500, "EXPORT_FAILED", message, cause); }

    public int status() { return status; }
    public String code() { return code; }
}
