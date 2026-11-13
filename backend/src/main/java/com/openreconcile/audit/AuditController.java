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
    private final MatchAuditService audit;

    public AuditController(MatchHistoryService history, MatchAuditService audit) {
        this.history = history;
        this.audit = audit;
    }

    @GetMapping("/history")
    public HistoryPage history(@RequestParam(name = "paymentId", required = false) Long paymentId,
                               @RequestParam(name = "invoiceId", required = false) Long invoiceId,
                               @RequestParam(name = "proposalId", required = false) Long proposalId,
                               @RequestParam(name = "event", required = false) String event,
                               @RequestParam(name = "page", required = false) Integer page,
                               @RequestParam(name = "size", required = false) Integer size) {
        return history.list(paymentId, invoiceId, proposalId, event, page, size);
    }

    @GetMapping("/history/{id}")
    public HistoryDetail historyDetail(@PathVariable("id") long id) {
        return history.get(id);
    }

    @GetMapping("/findings")
    public FindingPage findings(@RequestParam(name = "status", required = false) String status,
                                @RequestParam(name = "runId", required = false) Long runId,
                                @RequestParam(name = "page", required = false) Integer page,
                                @RequestParam(name = "size", required = false) Integer size) {
        return audit.findings(parseStatus(status), runId, page, size);
    }

    @GetMapping("/runs")
    public AuditRunPage runs(@RequestParam(name = "page", required = false) Integer page,
                             @RequestParam(name = "size", required = false) Integer size) {
        return audit.runs(page, size);
    }

    @GetMapping("/runs/{id}")
    public AuditRunResult runResult(@PathVariable("id") long id) {
        return audit.runResult(id);
    }

    @GetMapping("/rules")
    public List<RuleInfo> rules() {
        return audit.rulesCatalog();
    }
}
