package com.openreconcile.ingest.ocr;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** What the OCR engine read from one page. {@code meanConfidence} is 0..1 over all words. */
public record OcrResult(String text, List<OcrWord> words, double meanConfidence) {
    public OcrResult {
        text = text == null ? "" : text;
        words = words == null ? List.of() : List.copyOf(words);
    }

    public static OcrResult ofWords(List<OcrWord> words) {
        List<TextLine> lines = lines(words);
        StringBuilder sb = new StringBuilder();
        for (TextLine l : lines) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(l.text());
        }
        double mean = words.isEmpty() ? 0.0 : words.stream().mapToDouble(OcrWord::confidence).average().orElse(0.0);
        return new OcrResult(sb.toString(), words, mean);
    }

    public static OcrResult empty() {
        return new OcrResult("", List.of(), 0.0);
    }

    public List<TextLine> lines() {
        return lines(words);
    }

    /**
     * Groups words into rows by vertical overlap, then cuts a row into separate lines wherever the gap between
     * two neighbours is wider than 2.5 times the word height. That keeps "Acme Co" at the left of a check apart
     * from "No. 5521" on the same row at the right. Lines come back top to bottom, left to right.
     */
    public static List<TextLine> lines(List<OcrWord> words) {
        List<OcrWord> sorted = new ArrayList<>();
        for (OcrWord w : words) {
            if (!w.text().isBlank()) sorted.add(w);
        }
        sorted.sort(Comparator.comparingInt(w -> w.y() + w.h() / 2));
        List<List<OcrWord>> rows = new ArrayList<>();
        List<OcrWord> row = null;
        double rowCenter = 0;
        double rowHeight = 0;
        for (OcrWord w : sorted) {
            double c = w.y() + w.h() / 2.0;
            if (row != null && Math.abs(c - rowCenter) <= 0.6 * Math.max(rowHeight, w.h())) {
                row.add(w);
                int n = row.size();
                rowCenter = rowCenter + (c - rowCenter) / n;
                rowHeight = Math.max(rowHeight, w.h());
            } else {
                row = new ArrayList<>();
                row.add(w);
                rows.add(row);
                rowCenter = c;
                rowHeight = w.h();
            }
        }
        List<TextLine> lines = new ArrayList<>();
        for (List<OcrWord> r : rows) {
            r.sort(Comparator.comparingInt(OcrWord::x));
            double h = r.stream().mapToInt(OcrWord::h).max().orElse(0);
            List<OcrWord> cur = new ArrayList<>();
            for (OcrWord w : r) {
                if (!cur.isEmpty()) {
                    OcrWord prev = cur.get(cur.size() - 1);
                    if (w.x() - (prev.x() + prev.w()) > 2.5 * h) {
                        lines.add(toLine(cur));
                        cur = new ArrayList<>();
                    }
                }
                cur.add(w);
            }
            if (!cur.isEmpty()) lines.add(toLine(cur));
        }
        lines.sort(Comparator.comparingInt(TextLine::centerY).thenComparingInt(TextLine::x));
        return lines;
    }

    private static TextLine toLine(List<OcrWord> ws) {
        StringBuilder sb = new StringBuilder();
        int x0 = Integer.MAX_VALUE;
        int y0 = Integer.MAX_VALUE;
        int x1 = Integer.MIN_VALUE;
        int y1 = Integer.MIN_VALUE;
        double conf = 0;
        for (OcrWord w : ws) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(w.text());
            x0 = Math.min(x0, w.x());
            y0 = Math.min(y0, w.y());
            x1 = Math.max(x1, w.x() + w.w());
            y1 = Math.max(y1, w.y() + w.h());
            conf += w.confidence();
        }
        return new TextLine(sb.toString(), List.copyOf(ws), x0, y0, x1 - x0, y1 - y0, conf / ws.size());
    }
}
