package com.openreconcile.ai;

/** The AI model could not be called or did not answer. The message is safe to show and names no secret. */
public class AiCallException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public AiCallException(String message) {
        super(message);
    }

    public AiCallException(String message, Throwable cause) {
        super(message, cause);
    }
}
