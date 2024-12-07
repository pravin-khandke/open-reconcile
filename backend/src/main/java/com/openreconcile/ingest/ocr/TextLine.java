package com.openreconcile.ingest.ocr;

import java.util.List;

/** Words that sit on one visual line, left to right, with their joint bounding box. */
public record TextLine(String text, List<OcrWord> words, int x, int y, int w, int h, double confidence) {
    public int centerX() { return x + w / 2; }
    public int centerY() { return y + h / 2; }
}
