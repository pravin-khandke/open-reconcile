package com.openreconcile.ingest.ocr;

import java.util.ArrayList;
import java.util.List;

/** Builds a hand-made OcrResult: each text goes on its own row at a given position, split into words. */
final class PageBuilder {
    static final int CHAR_W = 24;
    static final int H = 40;
    private final List<OcrWord> words = new ArrayList<>();

    static PageBuilder page() {
        return new PageBuilder();
    }

    PageBuilder line(int x, int y, String text, double confidence) {
        int cx = x;
        for (String w : text.split(" ")) {
            if (w.isEmpty()) continue;
            int width = w.length() * CHAR_W;
            words.add(new OcrWord(w, confidence, cx, y, width, H));
            cx += width + CHAR_W / 2;
        }
        return this;
    }

    PageBuilder line(int x, int y, String text) {
        return line(x, y, text, 0.95);
    }

    /** The parts of a normal US check, without the amount, date, number or MICR line. */
    PageBuilder usFrame() {
        return line(100, 100, "Acme Trading Co").line(100, 150, "123 Main Street").line(100, 200, "Springfield IL 62704")
                .line(100, 400, "Pay to the order of Global Supplies")
                .line(100, 550, "One thousand two hundred fifty and 00/100 Dollars")
                .line(100, 800, "Memo Invoice 8841");
    }

    OcrResult build() {
        return OcrResult.ofWords(words);
    }
}
