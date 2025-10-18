package com.openreconcile.review;

import com.openreconcile.mapping.MappingController;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/** JSON errors for the review API. Nothing here reveals a stack trace, an SQL text or a server path. */
@RestControllerAdvice(assignableTypes = {ReviewController.class, MappingController.class})
class ReviewErrorAdvice {
    private static final Logger log = LoggerFactory.getLogger(ReviewErrorAdvice.class);

    @ExceptionHandler(ReviewException.class)
    ResponseEntity<Map<String, String>> refused(ReviewException e) {
        return body(e.status(), e.code(), e.getMessage());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<Map<String, String>> unreadable(HttpMessageNotReadableException e) {
        return body(400, "INVALID", "the request body is missing, not valid JSON, too large or has unknown or mistyped fields");
    }

    @ExceptionHandler({MethodArgumentTypeMismatchException.class, MissingServletRequestParameterException.class})
    ResponseEntity<Map<String, String>> badParameter(Exception e) {
        return body(400, "INVALID", "a path or query parameter is missing or has the wrong type");
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<Map<String, String>> mediaType(HttpMediaTypeNotSupportedException e) {
        return body(415, "UNSUPPORTED", "the request body must be application/json");
    }

    @ExceptionHandler({DataAccessException.class, RuntimeException.class})
    ResponseEntity<Map<String, String>> unexpected(Exception e) {
        log.error("review request failed", e);
        return body(500, "ERROR", "the request could not be processed");
    }

    private static ResponseEntity<Map<String, String>> body(int status, String code, String message) {
        return ResponseEntity.status(HttpStatus.valueOf(status)).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("error", message, "code", code));
    }
}
