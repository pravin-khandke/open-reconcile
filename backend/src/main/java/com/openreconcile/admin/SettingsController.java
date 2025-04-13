package com.openreconcile.admin;

import com.openreconcile.ingest.RequireAjaxHeader;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/settings")
public class SettingsController {
    private final SettingsService settings;

    public SettingsController(SettingsService settings) {
        this.settings = settings;
    }

    @GetMapping
    public Map<String, String> get() {
        return settings.all();
    }

    @PutMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @RequireAjaxHeader(multipart = false)
    public ResponseEntity<?> put(@RequestBody Map<String, Object> body, Authentication auth) {
        Map<String, String> changes = new LinkedHashMap<>();
        Map<String, String> errors = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : body.entrySet()) {
            Object v = e.getValue();
            if (v instanceof String || v instanceof Number) changes.put(e.getKey(), v.toString());
            else errors.put(e.getKey(), "value must be a string or number");
        }
        if (!errors.isEmpty()) return ResponseEntity.badRequest().body(Map.of("errors", errors));
        try {
            return ResponseEntity.ok(settings.apply(changes, auth.getName()));
        } catch (SettingsValidationException ex) {
            return ResponseEntity.badRequest().body(Map.of("errors", ex.getErrors()));
        }
    }
}
