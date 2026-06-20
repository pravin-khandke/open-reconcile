package com.openreconcile.audit;

/** Where an audit finding came from. Deterministic rules never call an AI model. */
public enum AuditSource {
    DETERMINISTIC,
    AI
}
