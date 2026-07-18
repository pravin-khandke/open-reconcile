package com.openreconcile.audit;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Small fluent builder for audit snapshots used by the deterministic rule tests. */
public final class TestSnapshots {
    private TestSnapshots() {}

    public static Builder match() {
        return new Builder();
    }

    public static Builder from(MatchSnapshot m) {
        Builder b = new Builder();
        b.historyId = m.historyId();
        b.proposalId = m.proposalId();
        b.event = m.event();
        b.matchCase = m.matchCase();
        b.confidence = m.confidence();
        b.difference = m.difference();
        b.warning = m.warning();
        b.edited = m.edited();
        b.contested = m.contested();
        b.evidence = m.evidence();
        b.payments = new ArrayList<>(m.payments());
        b.invoices = new ArrayList<>(m.invoices());
        b.allocations = new ArrayList<>(m.allocations());
        b.extras = new LinkedHashMap<>(m.extrasMap());
        b.settings = m.settings();
        b.actor = m.actor();
        b.source = m.source();
        b.occurredAt = m.occurredAt();
        return b;
    }

    /** A clean approved exact match: payment 1 pays invoice 10 fully, same customer name, same currency, date inside the window. */
    public static MatchSnapshot cleanApproved() {
        return match().event("APPROVED").matchCase("EXACT").confidence("0.95").difference("0")
                .payment(1, "100.0000", "USD", "2025-01-15", "Acme Traders", "APPROVED", false, true, false,
                        Set.of(), null, null, null)
                .invoice(10, "INV-1", "Acme Traders", "100.0000", "USD", "2025-01-01", "2025-01-20", "0.0000")
                .allocation(1, 10, "100.0000", "CONFIRMED")
                .build();
    }

    /** The same well-formed match still waiting for approval. */
    public static MatchSnapshot cleanProposed() {
        return match().event("PROPOSED").matchCase("EXACT").confidence("0.95").difference("0")
                .payment(1, "100.0000", "USD", "2025-01-15", "Acme Traders", "PROPOSED", false, true, false,
                        Set.of(), null, null, null)
                .invoice(10, "INV-1", "Acme Traders", "100.0000", "USD", "2025-01-01", "2025-01-20", "100.0000")
                .allocation(1, 10, "100.0000", "PROPOSED")
                .build();
    }

    public static final class Builder {
        long historyId = 1;
        Long proposalId = 1L;
        String event = "APPROVED";
        String matchCase = "EXACT";
        BigDecimal confidence = new BigDecimal("0.95");
        BigDecimal difference = BigDecimal.ZERO;
        boolean warning;
        boolean edited;
        boolean contested;
        String evidence = "";
        List<SnapshotPayment> payments = new ArrayList<>();
        List<SnapshotInvoice> invoices = new ArrayList<>();
        List<SnapshotAllocation> allocations = new ArrayList<>();
        Map<String, Object> extras = new LinkedHashMap<>();
        SnapshotSettings settings = SnapshotSettings.defaults();
        String actor = "tester";
        String source = "REVIEWER";
        java.time.Instant occurredAt = java.time.Instant.parse("2025-02-01T10:00:00Z");

        public Builder historyId(long v) { this.historyId = v; return this; }
        public Builder proposalId(Long v) { this.proposalId = v; return this; }
        public Builder event(String v) { this.event = v; return this; }
        public Builder matchCase(String v) { this.matchCase = v; return this; }
        public Builder confidence(String v) { this.confidence = v == null ? null : new BigDecimal(v); return this; }
        public Builder difference(String v) { this.difference = v == null ? null : new BigDecimal(v); return this; }
        public Builder warning(boolean v) { this.warning = v; return this; }
        public Builder edited(boolean v) { this.edited = v; return this; }
        public Builder contested(boolean v) { this.contested = v; return this; }
        public Builder evidence(String v) { this.evidence = v; return this; }
        public Builder settings(SnapshotSettings v) { this.settings = v; return this; }
        public Builder tolerance(String v) { this.settings = new SnapshotSettings(new BigDecimal(v), settings.dateWindowDays(),
                settings.maxSplitInvoices(), settings.confidenceLow(), settings.confidenceHigh(), settings.ocrLowConfidence()); return this; }
        public Builder windowDays(int v) { this.settings = new SnapshotSettings(settings.amountTolerance(), v,
                settings.maxSplitInvoices(), settings.confidenceLow(), settings.confidenceHigh(), settings.ocrLowConfidence()); return this; }
        public Builder maxSplit(int v) { this.settings = new SnapshotSettings(settings.amountTolerance(), settings.dateWindowDays(),
                v, settings.confidenceLow(), settings.confidenceHigh(), settings.ocrLowConfidence()); return this; }
        public Builder confidenceLow(String v) { this.settings = new SnapshotSettings(settings.amountTolerance(), settings.dateWindowDays(),
                settings.maxSplitInvoices(), new BigDecimal(v), settings.confidenceHigh(), settings.ocrLowConfidence()); return this; }
        public Builder extra(String key, Object value) { this.extras.put(key, value); return this; }
        public Builder confirmedOverpayment(boolean v) { return extra("confirmedOverpayment", v); }
        public Builder confirmedUnderpayment(boolean v) { return extra("confirmedUnderpayment", v); }
        public Builder acknowledgedLowConfidence(boolean v) { return extra("acknowledgedLowConfidence", v); }

        public Builder payment(long id, String amount, String currency, String date, String payer, String status,
                               boolean returnEntry, boolean proposable, boolean needsManual, Set<String> lowOcr,
                               String utr, String reference, String chequeNo) {
            payments.add(new SnapshotPayment(id, "STATEMENT", amount == null ? null : new BigDecimal(amount), currency,
                    date == null ? null : LocalDate.parse(date), reference, utr, chequeNo, payer, null,
                    status == null ? ("APPROVED".equals(event) ? "APPROVED" : "PROPOSED") : status,
                    returnEntry, proposable, needsManual, lowOcr, null));
            return this;
        }

        public Builder payment(long id, String amount, String currency, String date, String payer) {
            return payment(id, amount, currency, date, payer, null, false, true, false, Set.of(), null, null, null);
        }

        public Builder payment(SnapshotPayment p) {
            payments.removeIf(old -> old.id() == p.id());
            payments.add(p);
            return this;
        }

        public Builder invoice(long id, String number, String customerName, String amount, String currency,
                               String issue, String due, String remaining) {
            invoices.add(new SnapshotInvoice(id, id * 10, "C-" + id, customerName, number,
                    amount == null ? null : new BigDecimal(amount), currency,
                    issue == null ? null : LocalDate.parse(issue), due == null ? null : LocalDate.parse(due),
                    remaining == null ? null : new BigDecimal(remaining)));
            return this;
        }

        public Builder invoice(SnapshotInvoice i) {
            invoices.add(i);
            return this;
        }

        public Builder allocation(long paymentId, long invoiceId, String amount, String status) {
            allocations.add(new SnapshotAllocation(paymentId, invoiceId, amount == null ? null : new BigDecimal(amount), status));
            return this;
        }

        public Builder allocation(long paymentId, long invoiceId, String amount) {
            String status = ("APPROVED".equals(event) || "EXPORTED".equals(event)) ? "CONFIRMED" : "PROPOSED";
            return allocation(paymentId, invoiceId, amount, status);
        }

        public Builder allocations(SnapshotAllocation... more) {
            for (SnapshotAllocation a : more) allocations.add(a);
            return this;
        }

        public Builder noAllocations() {
            allocations.clear();
            return this;
        }

        public MatchSnapshot build() {
            return new MatchSnapshot(historyId, proposalId, event, matchCase, confidence, difference, warning, edited,
                    contested, evidence, payments, invoices, allocations, MatchSnapshot.toExtrasNode(extras), settings,
                    actor, source, occurredAt);
        }
    }
}
