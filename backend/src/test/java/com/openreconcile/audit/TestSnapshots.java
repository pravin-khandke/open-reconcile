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
}
