package com.openreconcile.audit;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Turns an {@link AuditException} into the JSON error shape the review API already uses. */
@RestControllerAdvice(assignableTypes = {AuditController.class})
public class AuditErrorAdvice {
    @ExceptionHandler(AuditException.class)
    public ResponseEntity<Map<String, Object>> handle(AuditException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", e.getMessage());
        body.put("code", e.code());
        return ResponseEntity.status(e.status()).body(body);
    }
}
