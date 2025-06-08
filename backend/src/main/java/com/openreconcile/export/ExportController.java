package com.openreconcile.export;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openreconcile.ingest.RequireAjaxHeader;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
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

    public record ReExportRequest(Long outputProfileId, Boolean force) {}

    private final ExportService service;
    private final ExportReadService reads;

    ExportController(ExportService service, ExportReadService reads) {
        this.service = service;
        this.reads = reads;
    }

    /** Output profiles to choose from: id, name and format only. Any logged in ADMIN or REVIEWER. */
    @GetMapping("/profiles")
    public java.util.List<ExportReadService.ProfileItem> profiles() {
        return reads.profiles();
    }

    /** Export batches, newest first. The page size is capped at {@value ExportReadService#MAX_PAGE_SIZE}. File names only. */
    @GetMapping("/batches")
    public ExportReadService.BatchPage batches(@RequestParam(name = "page", defaultValue = "0") int page,
                                               @RequestParam(name = "size", defaultValue = "20") int size) {
        return reads.batches(page, size);
    }

    /** How many APPROVED payments and CONFIRMED allocations a normal export would write now. */
    @GetMapping("/ready")
    public ExportReadService.Ready ready() {
        return reads.ready();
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
        return summary(service.export(req.outputProfileId(), auth.getName()));
    }

    /**
     * Writes the rows of an earlier batch again to a new file: the recovery path when a file was lost or could not
     * be published. The body is optional: {@code {"outputProfileId": n, "force": true}}. The profile defaults to the batch's own.
     * {@code force} is only needed to regenerate an unpublished batch whose files are both missing (409 otherwise). Statuses do not change.
     */
    @PostMapping("/batches/{id}/re-export")
    @RequireAjaxHeader(multipart = false)
    public Map<String, Object> reExport(@PathVariable("id") long id, @RequestBody(required = false) JsonNode body, Authentication auth) {
        ReExportRequest req = null;
        if (body != null && !body.isNull()) {
            try {
                req = STRICT.treeToValue(body, ReExportRequest.class);
            } catch (JsonProcessingException | IllegalArgumentException e) {
                throw ExportException.badRequest("the request body has unknown or mistyped fields");
            }
        }
        boolean force = req != null && Boolean.TRUE.equals(req.force());
        return summary(service.reExport(req == null ? null : req.outputProfileId(), id, force, auth.getName()));
    }

    private static Map<String, Object> summary(ExportResult r) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("batchId", r.batchId());
        out.put("fileName", r.fileName());
        out.put("rows", r.rows());
        out.put("payments", r.payments());
        out.put("message", r.message());
        return out;
    }
}
