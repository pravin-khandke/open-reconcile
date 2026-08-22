package com.openreconcile.audit.rules;

import static com.openreconcile.audit.rules.RuleSupport.evidence;

import com.openreconcile.audit.AuditContext;
import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.MatchSnapshot;
import com.openreconcile.audit.SnapshotAllocation;
import com.openreconcile.audit.SnapshotInvoice;
import com.openreconcile.audit.SnapshotPayment;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * A payment dated far outside the invoice's issue-to-due range (more than the date window before the
 * issue date or after the due date) can mean a wrong invoice or a wrong date. Reported as a warning.
 */
@Component
public class DateOutsideWindowRule implements DeterministicRule {
    public static final String CODE = "DATE_OUTSIDE_WINDOW";

    @Override public String code() { return CODE; }
    @Override public String title() { return "Payment date is outside the invoice window"; }
}
