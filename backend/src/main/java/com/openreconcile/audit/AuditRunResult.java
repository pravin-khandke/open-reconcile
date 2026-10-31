package com.openreconcile.audit;

import java.util.List;

/** The outcome of one audit run: its summary and the findings touched by this run. */
public record AuditRunResult(AuditRunView run, List<FindingView> findings) {}
