package com.openreconcile.admin;

import com.openreconcile.auth.Role;
import com.openreconcile.ingest.RequireAjaxHeader;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** Users of the application. ADMIN only (SecurityConfig). Passwords are never returned, logged or audited. */
@RestController
@RequestMapping("/api/admin/users")
public class UserAdminController {
    public record CreateRequest(String username, String password, String role, String displayName) {
        @Override public String toString() { return "CreateRequest[username=" + username + ", password=***]"; }
    }

    public record UpdateRequest(String role, Boolean enabled, String displayName) {}

    public record PasswordRequest(String password) {
        @Override public String toString() { return "PasswordRequest[password=***]"; }
    }

    private final UserAdminService service;

    public UserAdminController(UserAdminService service) {
        this.service = service;
    }

    @GetMapping
    public List<UserView> list() {
        return service.list();
    }

    @GetMapping("/{id}")
    public UserView get(@PathVariable long id) {
        return service.get(id);
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @RequireAjaxHeader(multipart = false)
    public ResponseEntity<UserView> create(@RequestBody com.fasterxml.jackson.databind.JsonNode node, Authentication auth) {
        CreateRequest b = StrictJson.read(node, CreateRequest.class);
        Role role = role(b.role());
        return ResponseEntity.status(HttpStatus.CREATED).body(service.create(b.username(), b.password(), role, b.displayName(), auth.getName()));
    }

    @PutMapping(value = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @RequireAjaxHeader(multipart = false)
    public UserView update(@PathVariable long id, @RequestBody com.fasterxml.jackson.databind.JsonNode node, Authentication auth) {
        UpdateRequest b = StrictJson.read(node, UpdateRequest.class);
        Map<String, String> errors = new LinkedHashMap<>();
        if (b.enabled() == null) errors.put("enabled", "enabled is required");
        Role role = null;
        try {
            role = role(b.role());
        } catch (AdminException e) {
            errors.putAll(e.errors());
        }
        if (!errors.isEmpty()) throw AdminException.invalid(errors);
        return service.update(id, role, b.enabled(), b.displayName(), auth.getName());
    }

    @PostMapping("/{id}/disable")
    @RequireAjaxHeader(multipart = false)
    public UserView disable(@PathVariable long id, Authentication auth) {
        return service.setEnabled(id, false, auth.getName());
    }

    @PostMapping("/{id}/enable")
    @RequireAjaxHeader(multipart = false)
    public UserView enable(@PathVariable long id, Authentication auth) {
        return service.setEnabled(id, true, auth.getName());
    }

    @PutMapping(value = "/{id}/password", consumes = MediaType.APPLICATION_JSON_VALUE)
    @RequireAjaxHeader(multipart = false)
    public Map<String, String> resetPassword(@PathVariable long id, @RequestBody com.fasterxml.jackson.databind.JsonNode node, Authentication auth) {
        PasswordRequest b = StrictJson.read(node, PasswordRequest.class);
        service.resetPassword(id, b.password(), auth.getName());
        return Map.of("status", "password reset");
    }

    @DeleteMapping("/{id}")
    @RequireAjaxHeader(multipart = false)
    public Map<String, String> delete(@PathVariable long id, Authentication auth) {
        service.delete(id, auth.getName());
        return Map.of("status", "deleted");
    }

    private static Role role(String raw) {
        try {
            if (raw != null) return Role.valueOf(raw);
        } catch (IllegalArgumentException ignored) {
            // falls through to the field error
        }
        throw AdminException.invalid(Map.of("role", "role must be ADMIN or REVIEWER"));
    }
}
