package com.openreconcile.audit;

import java.util.List;

/** A page of audit findings, most serious first. */
public record FindingPage(List<FindingView> content, int page, int size, long totalElements, int totalPages) {}
