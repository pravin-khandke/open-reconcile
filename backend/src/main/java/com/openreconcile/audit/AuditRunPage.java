package com.openreconcile.audit;

import java.util.List;

/** A page of audit runs, newest first. */
public record AuditRunPage(List<AuditRunView> content, int page, int size, long totalElements, int totalPages) {}
