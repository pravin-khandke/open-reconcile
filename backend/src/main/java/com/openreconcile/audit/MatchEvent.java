package com.openreconcile.audit;

/** The match actions kept in the history table. Names are stored as text. */
public enum MatchEvent {
    /** The matching job proposed a payment-to-invoice match. */
    PROPOSED,
    /** A reviewer linked an invoice or created a match by hand. */
    LINKED,
    /** A reviewer removed an invoice link. */
    UNLINKED,
    /** A reviewer approved the match. */
    APPROVED,
    /** A reviewer reopened an approved payment. */
    REOPENED,
    /** A reviewer marked the payment unmatched. */
    UNMATCHED,
    /** A proposal was dropped because its payments or invoices changed (stale) or a payment was edited. */
    EXPIRED,
    /** An approved payment was exported. */
    EXPORTED;

    /**
     * True for events that can leave a live proposal or approved match that an audit should look at.
     * An UNLINKED event is only live when the proposal still exists; the service checks that from the
     * snapshot extras, because an unlink of the last invoice records the state before the proposal is deleted.
     */
    public boolean isActiveMatch() {
        return this == PROPOSED || this == LINKED || this == UNLINKED || this == REOPENED
                || this == APPROVED || this == EXPORTED;
    }
}
