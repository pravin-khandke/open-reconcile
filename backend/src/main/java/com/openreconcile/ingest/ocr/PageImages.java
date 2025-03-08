package com.openreconcile.ingest.ocr;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Iterator;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

/**
 * Decodes uploaded images safely. The size is read from the header first and an image above
 * {@value #MAX_PIXELS} pixels, or above {@value #MAX_SIDE} pixels on a side, is refused before any pixel is
 * decoded, so a small hostile file cannot make the application allocate gigabytes.
 */
public final class PageImages {
    public static final long MAX_PIXELS = 50_000_000L;
    public static final int MAX_SIDE = 25_000;

    private PageImages() {}

    /** Checks the limits for a size already known (for example the size a PDF page would render at). */
    public static void checkSize(long width, long height, String what) throws OcrException {
        checkSize(width, height, what, MAX_PIXELS);
    }

    /** Same check with a lower pixel limit, for callers that only show the image. */
    public static void checkSize(long width, long height, String what, long maxPixels) throws OcrException {
        if (width <= 0 || height <= 0) throw new OcrException(what + " has no size");
        if (width > MAX_SIDE || height > MAX_SIDE) {
            throw new OcrException(what + " is too large: " + width + " x " + height + " pixels, the limit is "
                    + MAX_SIDE + " pixels on a side");
        }
        if (width * height > maxPixels) {
            throw new OcrException(what + " is too large: " + (width * height / 1_000_000) + " megapixels, the limit is "
                    + (maxPixels / 1_000_000) + " megapixels");
        }
    }

    /** Decodes the first image in the bytes. Throws {@link OcrException} for an unreadable or oversized image. */
    public static BufferedImage read(byte[] bytes, String what) throws OcrException {
        return read(bytes, what, MAX_PIXELS);
    }

    /** Same as {@link #read(byte[], String)} with a lower pixel limit, checked from the header before decoding. */
    public static BufferedImage read(byte[] bytes, String what, long maxPixels) throws OcrException {
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            if (in == null) throw new OcrException(what + " is not a readable image");
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) throw new OcrException(what + " is not a supported image format");
            ImageReader reader = readers.next();
            try {
                reader.setInput(in, true, true);
                checkSize(reader.getWidth(0), reader.getHeight(0), what, maxPixels);
                BufferedImage img = reader.read(0);
                if (img == null) throw new OcrException(what + " is not a readable image");
                return img;
            } finally {
                reader.dispose();
            }
        } catch (OcrException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw new OcrException(what + " is corrupt or not a readable image", false, e);
        } catch (OutOfMemoryError e) {
            throw new OcrException(what + " is too large to process", false, e);
        }
    }
}
