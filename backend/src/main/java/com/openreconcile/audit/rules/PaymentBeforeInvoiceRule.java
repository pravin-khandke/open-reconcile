package com.openreconcile.audit.rules;

import static com.openreconcile.audit.rules.RuleSupport.evidence;

import com.openreconcile.audit.AuditContext;
import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.MatchSnapshot;
import com.openreconcile.audit.SnapshotAllocation;
import com.openreconcile.audit.SnapshotInvoice;
import com.openreconcile.audit.SnapshotPayment;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * A payment dated before the invoice it pays was issued is suspicious: it may be a wrong invoice, a
 * misread date or an advance payment entered under the wrong invoice. Within the date window it is a
 * warning; further back than the window it is critical.
 */
@Component
public class PaymentBeforeInvoiceRule implements DeterministicRule {
    public static final String CODE = "PAYMENT_BEFORE_INVOICE";

    @Override public String code() { return CODE; }
    @Override public String title() { return "Payment is dated before the invoice"; }
}
