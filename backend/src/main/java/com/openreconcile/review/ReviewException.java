package com.openreconcile.review;

/** A review request that was refused. The status becomes the HTTP status and the message is safe to show. */
public class ReviewException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    private final int status;
    private final String code;

    public ReviewException(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public static ReviewException badRequest(String message) {
        return new ReviewException(400, "INVALID", message);
    }

    public static ReviewException notFound(String message) {
        return new ReviewException(404, "NOT_FOUND", message);
    }

    public static ReviewException conflict(String code, String message) {
        return new ReviewException(409, code, message);
    }

    public int status() { return status; }
    public String code() { return code; }
}
