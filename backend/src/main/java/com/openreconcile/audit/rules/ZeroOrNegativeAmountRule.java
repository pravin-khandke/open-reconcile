package com.openreconcile.audit.rules;

import static com.openreconcile.audit.rules.RuleSupport.evidence;
import static com.openreconcile.audit.rules.RuleSupport.money;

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
import org.springframework.stereotype.Component;

/** Payments, allocations and invoices in a match must be positive amounts. Zero or negative is a data error. */
@Component
public class ZeroOrNegativeAmountRule implements DeterministicRule {
    public static final String CODE = "ZERO_OR_NEGATIVE_AMOUNT";

    @Override public String code() { return CODE; }
    @Override public String title() { return "Zero or negative amount in a match"; }
}
