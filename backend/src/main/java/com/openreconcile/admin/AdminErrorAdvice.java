package com.openreconcile.admin;

import com.openreconcile.profile.ProfileController;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

/** JSON errors for the admin APIs. No stack trace, SQL text, server path or request body ever reaches the client or the log. */
@RestControllerAdvice(assignableTypes = {UserAdminController.class, PluginAdminController.class, ProfileController.class})
class AdminErrorAdvice {
    private static final Logger log = LoggerFactory.getLogger(AdminErrorAdvice.class);

    @ExceptionHandler(AdminException.class)
    ResponseEntity<Map<String, Object>> refused(AdminException e) {
        return body(e.status(), e.code(), e.getMessage(), e.errors());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<Map<String, Object>> unreadable(HttpMessageNotReadableException e) {
        return body(400, "INVALID", "the request body is missing, not valid JSON or has unknown or mistyped fields", null);
    }

    @ExceptionHandler({MethodArgumentTypeMismatchException.class, MissingServletRequestParameterException.class,
            MissingServletRequestPartException.class})
    ResponseEntity<Map<String, Object>> badParameter(Exception e) {
        return body(400, "INVALID", "a path or query parameter or a request part is missing or has the wrong type", null);
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<Map<String, Object>> mediaType(HttpMediaTypeNotSupportedException e) {
        return body(415, "UNSUPPORTED", "the request body has an unsupported content type", null);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<Map<String, Object>> method(HttpRequestMethodNotSupportedException e) {
        return body(405, "METHOD_NOT_ALLOWED", "method not allowed", null);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<Map<String, Object>> tooLarge(MaxUploadSizeExceededException e) {
        return body(413, "TOO_LARGE", "the upload is too large", null);
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    ResponseEntity<Map<String, Object>> conflict(OptimisticLockingFailureException e) {
        return body(409, "VERSION_CONFLICT", "someone else changed this record meanwhile, reload it and try again", null);
    }

    @ExceptionHandler({DataAccessException.class, RuntimeException.class})
    ResponseEntity<Map<String, Object>> unexpected(Exception e) {
        // the exception class only: messages of data errors can contain values
        log.error("admin request failed: {}", e.getClass().getName());
        return body(500, "ERROR", "the request could not be processed", null);
    }

    private static ResponseEntity<Map<String, Object>> body(int status, String code, String message, Map<String, String> errors) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("error", message);
        m.put("code", code);
        if (errors != null && !errors.isEmpty()) m.put("errors", errors);
        return ResponseEntity.status(HttpStatus.valueOf(status)).contentType(MediaType.APPLICATION_JSON).body(m);
    }
}
