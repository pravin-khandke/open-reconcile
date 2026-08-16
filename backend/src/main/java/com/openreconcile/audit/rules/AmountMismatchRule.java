package com.openreconcile.audit.rules;

import static com.openreconcile.audit.rules.RuleSupport.allocatedPerInvoice;
import static com.openreconcile.audit.rules.RuleSupport.allocationsFor;
import static com.openreconcile.audit.rules.RuleSupport.evidence;
import static com.openreconcile.audit.rules.RuleSupport.money;
import static com.openreconcile.audit.rules.RuleSupport.nz;

import com.openreconcile.audit.AuditContext;
import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.MatchSnapshot;
import com.openreconcile.audit.SnapshotAllocation;
import com.openreconcile.audit.SnapshotInvoice;
import com.openreconcile.audit.SnapshotPayment;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Checks the sums of a match. Allocations of a payment may not exceed the payment. A payment that is
 * larger than what is allocated (an overpayment left unapplied) needs an explicit confirmation on
 * approval; without it an approved match is critical and a pending proposal is a warning. An approved
 * invoice that still has a remaining balance (an underpayment) also needs its confirmation.
 */
@Component
public class AmountMismatchRule implements DeterministicRule {
    public static final String CODE = "AMOUNT_MISMATCH";

    @Override public String code() { return CODE; }
    @Override public String title() { return "Payment and allocations differ"; }
}
