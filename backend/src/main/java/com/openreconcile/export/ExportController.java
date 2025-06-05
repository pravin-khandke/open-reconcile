package com.openreconcile.export;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openreconcile.ingest.RequireAjaxHeader;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Starts an export for ADMIN and REVIEWER users. The answer carries the batch summary and the file name, never the
 * server path. Without approved payments the answer has no batch id and rows 0.
 */
@RestController
@RequestMapping("/api/export")
public class ExportController {
    private static final ObjectMapper STRICT = new ObjectMapper().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    public record ExportRequest(Long outputProfileId) {}

    private final ExportService service;

    ExportController(ExportService service) {
        this.service = service;
    }

    @PostMapping
    @RequireAjaxHeader(multipart = false)
    public Map<String, Object> export(@RequestBody JsonNode body, Authentication auth) {
        ExportRequest req;
        try {
            req = STRICT.treeToValue(body, ExportRequest.class);
        } catch (JsonProcessingException | IllegalArgumentException e) {
            throw ExportException.badRequest("the request body has unknown or mistyped fields");
        }
        if (req == null || req.outputProfileId() == null) throw ExportException.badRequest("outputProfileId is required");
        ExportResult r = service.export(req.outputProfileId(), auth.getName());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("batchId", r.batchId());
        out.put("fileName", r.fileName());
        out.put("rows", r.rows());
        out.put("payments", r.payments());
        out.put("message", r.message());
        return out;
    }
}
