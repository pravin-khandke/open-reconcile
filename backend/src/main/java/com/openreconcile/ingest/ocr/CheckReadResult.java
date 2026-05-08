package com.openreconcile.ingest.ocr;

/**
 * What one check page reader returns: the parsed fields plus the memo text written on the check.
 * Both OCR routes fill the same record.
 */
public record CheckReadResult(CheckFields fields, String memo) {}
