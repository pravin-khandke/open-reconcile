package com.openreconcile.export;

import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** JSON errors for the export API. No stack trace, SQL text or server path. */
@RestControllerAdvice(assignableTypes = ExportController.class)
class ExportErrorAdvice {
    private static final Logger log = LoggerFactory.getLogger(ExportErrorAdvice.class);

    @ExceptionHandler(ExportException.class)
    ResponseEntity<Map<String, String>> refused(ExportException e) {
        return body(e.status(), e.code(), e.getMessage());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<Map<String, String>> unreadable(HttpMessageNotReadableException e) {
        return body(400, "INVALID", "the request body is missing or not valid JSON");
    }

    @ExceptionHandler(org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class)
    ResponseEntity<Map<String, String>> badParameter(RuntimeException e) {
        return body(400, "INVALID", "a query parameter has the wrong type");
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<Map<String, String>> mediaType(HttpMediaTypeNotSupportedException e) {
        return body(415, "UNSUPPORTED", "the request body must be application/json");
    }

    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<Map<String, String>> unexpected(RuntimeException e) {
        log.error("export request failed", e);
        return body(500, "ERROR", "the request could not be processed");
    }

    private static ResponseEntity<Map<String, String>> body(int status, String code, String message) {
        return ResponseEntity.status(HttpStatus.valueOf(status)).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("error", message, "code", code));
    }
}
