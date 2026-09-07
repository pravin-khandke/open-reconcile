package com.openreconcile.audit.rules;

import static com.openreconcile.audit.rules.RuleSupport.evidence;
import static com.openreconcile.audit.rules.RuleSupport.money;
import static com.openreconcile.audit.rules.RuleSupport.nz;

import com.openreconcile.audit.AuditContext;
import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.MatchSnapshot;
import com.openreconcile.audit.SnapshotAllocation;
import com.openreconcile.audit.SnapshotInvoice;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Looks across approved matches: the confirmed allocations to one invoice, over all proposals, may not
 * add up to more than the invoice amount. Two approved payments paying the same invoice is a critical
 * money error that a per-record check cannot see.
 */
@Component
public class InvoiceOverAllocatedRule implements DeterministicRule {
    public static final String CODE = "INVOICE_OVER_ALLOCATED";

    private record Part(MatchSnapshot snapshot, long paymentId, BigDecimal amount) {}

    @Override public String code() { return CODE; }
    @Override public String title() { return "Invoice received more than its amount"; }
}
