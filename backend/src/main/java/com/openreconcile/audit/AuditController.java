package com.openreconcile.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.openreconcile.ingest.RequireAjaxHeader;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The match history and audit API for ADMIN and REVIEWER users. Every state changing call requires the
 * {@code X-Requested-With: XMLHttpRequest} header because CSRF protection is off. Running the audit
 * never changes a payment or a match; resolving a finding only updates that finding.
 */
@RestController
@RequestMapping("/api/audit")
public class AuditController {
    private final MatchHistoryService history;
}
