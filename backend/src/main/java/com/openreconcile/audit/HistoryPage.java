package com.openreconcile.audit;

import java.util.List;

/** A page of match history rows, newest first. */
public record HistoryPage(List<HistoryView> content, int page, int size, long totalElements, int totalPages) {}
