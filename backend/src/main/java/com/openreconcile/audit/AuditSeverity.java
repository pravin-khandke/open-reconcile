package com.openreconcile.audit;

/** How serious an audit finding is. Deterministic rules use the same levels as AI findings. */
public enum AuditSeverity {
    INFO(0),
    WARNING(1),
    CRITICAL(2);

    private final int rank;

    AuditSeverity(int rank) {
        this.rank = rank;
    }

    public boolean atLeast(AuditSeverity other) {
        return rank >= other.rank;
    }

    public static AuditSeverity parse(String value, AuditSeverity fallback) {
        if (value == null) return fallback;
        try {
            return valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }
}
