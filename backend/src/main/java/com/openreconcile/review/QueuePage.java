package com.openreconcile.review;

import java.util.List;

public record QueuePage(List<QueueRow> content, int page, int size, long totalElements, int totalPages) {}
