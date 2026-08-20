package com.openreconcile.audit.rules;

import static com.openreconcile.audit.rules.RuleSupport.evidence;

import com.openreconcile.audit.AuditContext;
import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.MatchSnapshot;
import com.openreconcile.audit.SnapshotAllocation;
import com.openreconcile.audit.SnapshotInvoice;
import com.openreconcile.audit.SnapshotPayment;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Component;

/** A payment and the invoice it pays must be in the same currency. No conversion happens anywhere. */
@Component
public class CurrencyMismatchRule implements DeterministicRule {
    public static final String CODE = "CURRENCY_MISMATCH";

    @Override public String code() { return CODE; }
    @Override public String title() { return "Payment and invoice currencies differ"; }
}
