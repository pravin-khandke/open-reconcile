package com.openreconcile.audit.rules;

import static com.openreconcile.audit.rules.RuleSupport.evidence;

import com.openreconcile.audit.AuditContext;
import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.MatchEvent;
import com.openreconcile.audit.MatchSnapshot;
import com.openreconcile.audit.SnapshotPayment;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;

/** The payment status in a snapshot must agree with the event: approved matches hold APPROVED payments. */
@Component
public class PaymentStatusMismatchRule implements DeterministicRule {
    public static final String CODE = "PAYMENT_STATUS_MISMATCH";

    @Override public String code() { return CODE; }
    @Override public String title() { return "Payment status does not match the event"; }
}
