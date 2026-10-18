package com.openreconcile.audit.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.openreconcile.audit.MatchSnapshot;
import com.openreconcile.audit.SnapshotAllocation;
import com.openreconcile.audit.SnapshotInvoice;
import com.openreconcile.audit.SnapshotPayment;
import java.util.List;

/**
 * Builds the compact JSON the AI audit reads. Only facts needed to judge a match are included and long
 * narrations are shortened, which keeps the prompt small and the per-run cost predictable. The model
 * never sees bank files, check images or secrets, only this summary of already stored matches.
 */
public final class AiAuditInput {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int MAX_NARRATION = 300;

    private AiAuditInput() {}

    public static String json(List<MatchSnapshot> records) {
        ArrayNode root = JSON.createArrayNode();
        for (MatchSnapshot m : records) root.add(node(m));
        try {
            return JSON.writeValueAsString(root);
        } catch (Exception e) {
            throw new IllegalStateException("AI audit input could not be written", e);
        }
    }

    private static ObjectNode node(MatchSnapshot m) {
        ObjectNode n = JSON.createObjectNode();
        n.put("historyId", m.historyId());
        if (m.proposalId() != null) n.put("proposalId", m.proposalId());
        else n.putNull("proposalId");
        n.put("event", m.event());
        n.put("matchCase", m.matchCase());
        if (m.confidence() != null) n.put("confidence", m.confidence()); else n.putNull("confidence");
        if (m.difference() != null) n.put("difference", m.difference().toPlainString()); else n.putNull("difference");
        n.put("warning", m.warning());
        n.put("edited", m.edited());
        n.put("contested", m.contested());
        ObjectNode settings = n.putObject("settings");
        settings.put("amountTolerance", m.settings().amountTolerance().toPlainString());
        settings.put("dateWindowDays", m.settings().dateWindowDays());
        settings.put("maxSplitInvoices", m.settings().maxSplitInvoices());
        settings.put("confidenceLow", m.settings().confidenceLow().toPlainString());
        ObjectNode extras = n.putObject("confirmation");
        extras.put("overpayment", m.confirmedOverpayment());
        extras.put("underpayment", m.confirmedUnderpayment());
        extras.put("lowConfidenceAcknowledged", m.acknowledgedLowConfidence());
        ArrayNode payments = n.putArray("payments");
        for (SnapshotPayment p : m.payments()) {
            ObjectNode pn = payments.addObject();
            pn.put("id", p.id());
            pn.put("source", p.source());
            pn.put("amount", p.amount() == null ? null : p.amount().toPlainString());
            pn.put("currency", p.currency());
            pn.put("date", p.date() == null ? null : p.date().toString());
            pn.put("payer", p.payer());
            pn.put("reference", p.reference());
            pn.put("utr", p.utr());
            pn.put("chequeNo", p.chequeNo());
            pn.put("narration", truncate(p.narration(), MAX_NARRATION));
            pn.put("status", p.status());
            pn.put("returnEntry", p.returnEntry());
            pn.put("proposable", p.proposable());
            pn.put("needsManualEntry", p.needsManualEntry());
            ArrayNode low = pn.putArray("lowOcrFields");
            p.lowOcrFields().forEach(low::add);
        }
        ArrayNode invoices = n.putArray("invoices");
        for (SnapshotInvoice i : m.invoices()) {
            ObjectNode in = invoices.addObject();
            in.put("id", i.id());
            in.put("number", i.number());
            in.put("customerName", i.customerName());
            in.put("customerExternalRef", i.customerExternalRef());
            in.put("amount", i.amount() == null ? null : i.amount().toPlainString());
            in.put("currency", i.currency());
            in.put("issueDate", i.issueDate() == null ? null : i.issueDate().toString());
            in.put("dueDate", i.dueDate() == null ? null : i.dueDate().toString());
            in.put("remaining", i.remaining() == null ? null : i.remaining().toPlainString());
        }
        ArrayNode allocations = n.putArray("allocations");
        for (SnapshotAllocation a : m.allocations()) {
            ObjectNode an = allocations.addObject();
            an.put("paymentId", a.paymentId());
            an.put("invoiceId", a.invoiceId());
            an.put("amount", a.amount() == null ? null : a.amount().toPlainString());
            an.put("status", a.status());
        }
        return n;
    }

    private static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }
}
