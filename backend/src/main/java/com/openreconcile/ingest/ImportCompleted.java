package com.openreconcile.ingest;

/** Published after an import finished successfully and its payments are committed. */
public record ImportCompleted(long importFileId) {}
