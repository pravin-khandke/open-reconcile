package com.openreconcile.ingest.ocr;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;

/**
 * Prepares a page for Tesseract: grayscale, then a global Otsu threshold to pure black and white. Otsu needs
 * only a 256 entry histogram, so memory stays flat for large pages (an adaptive threshold needs an integral
 * image, which is several times the size of the page). Deskew is not done: a rotation search adds code and
 * risk for a small gain, because Tesseract itself copes with the few degrees of skew of a scanned check.
 */
final class ImagePreprocessor {
    private ImagePreprocessor() {}

    static BufferedImage prepare(BufferedImage src) {
        BufferedImage gray = toGray(src);
        byte[] px = ((DataBufferByte) gray.getRaster().getDataBuffer()).getData();
        int t = otsu(px);
        for (int i = 0; i < px.length; i++) px[i] = (byte) ((px[i] & 0xFF) > t ? 255 : 0);
        return gray;
    }

    static BufferedImage toGray(BufferedImage src) {
        BufferedImage gray = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_BYTE_GRAY);
        var g = gray.createGraphics();
        try {
            // paint on white first so a transparent PNG does not turn black
            g.setColor(java.awt.Color.WHITE);
            g.fillRect(0, 0, gray.getWidth(), gray.getHeight());
            g.drawImage(src, 0, 0, null);
        } finally {
            g.dispose();
        }
        return gray;
    }

    /** The threshold that best separates dark from light pixels. Pixels above it become white. */
    static int otsu(byte[] px) {
        long[] hist = new long[256];
        for (byte b : px) hist[b & 0xFF]++;
        long total = px.length;
        double sum = 0;
        for (int i = 0; i < 256; i++) sum += i * (double) hist[i];
        double sumB = 0;
        long wB = 0;
        double best = -1;
        int threshold = 127;
        for (int i = 0; i < 256; i++) {
            wB += hist[i];
            if (wB == 0) continue;
            long wF = total - wB;
            if (wF == 0) break;
            sumB += i * (double) hist[i];
            double mB = sumB / wB;
            double mF = (sum - sumB) / wF;
            double between = (double) wB * wF * (mB - mF) * (mB - mF);
            if (between > best) {
                best = between;
                threshold = i;
            }
        }
        return threshold;
    }
}
