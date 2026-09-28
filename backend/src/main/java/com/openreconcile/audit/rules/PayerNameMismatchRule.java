package com.openreconcile.audit.rules;

import static com.openreconcile.audit.rules.RuleSupport.evidence;
import static com.openreconcile.audit.rules.RuleSupport.normalizeName;

import com.openreconcile.audit.AuditContext;
import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.MatchSnapshot;
import com.openreconcile.audit.SnapshotAllocation;
import com.openreconcile.audit.SnapshotInvoice;
import com.openreconcile.audit.SnapshotPayment;
import com.openreconcile.matching.JaroWinkler;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * When a payment has a payer name and its invoices have customer names, the payer should resemble at
 * least one of the customers. A very low similarity (below 0.65) can mean the payment was matched to
 * the wrong customer; it is reported as a warning for a person to check.
 */
@Component
public class PayerNameMismatchRule implements DeterministicRule {
    public static final String CODE = "PAYER_NAME_MISMATCH";
    static final double MIN_SIMILARITY = 0.65;

    @Override public String code() { return CODE; }
    @Override public String title() { return "Payer name does not resemble the customer"; }
}
