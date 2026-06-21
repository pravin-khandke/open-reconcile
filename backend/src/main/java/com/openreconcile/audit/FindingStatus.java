package com.openreconcile.audit;

/** The review state of an audit finding. A finding never changes a payment by itself. */
public enum FindingStatus {
    OPEN,
    ACKNOWLEDGED,
    DISMISSED
}
