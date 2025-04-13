package com.openreconcile.review;

import com.openreconcile.ingest.UploadStore;
import com.openreconcile.ingest.ocr.OcrException;
import com.openreconcile.ingest.ocr.PageImages;
import com.openreconcile.ingest.plugin.CheckOcrPlugin;
import com.openreconcile.plugin.api.ParseException;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Renders the check image of a payment on demand as PNG. The only input is the database: the payment gives the
 * page and the import file record gives the stored path, which {@link UploadStore} still confirms is inside the
 * storage folder. A PDF page is rendered at 150 DPI, an image file is decoded and re-encoded as PNG. The size
 * limits are those of the OCR import ({@link PageImages}, {@link CheckOcrPlugin#renderPage}), except that the viewer
 * renders at most 25 megapixels instead of 50. Every problem
 * (no image, upload purged by retention, unreadable or too large file) is a plain 404 that names no path.
 * At most two images are rendered at once.
 */
@Component
class ReviewImages {
    private static final Logger log = LoggerFactory.getLogger(ReviewImages.class);
    static final int DPI = 150;
    /** The viewer renders at most 25 megapixels (the import accepts 50). Larger pages show no image. */
    static final long VIEWER_MAX_PIXELS = 25_000_000L;
    private static final String GONE = "no check image is available for this payment";

    private final JdbcTemplate jdbc;
    private final UploadStore uploads;
    private final Semaphore slots = new Semaphore(2);

    ReviewImages(JdbcTemplate jdbc, UploadStore uploads) {
        this.jdbc = jdbc;
        this.uploads = uploads;
    }

    byte[] png(long paymentId) {
        List<String[]> rows = jdbc.query("SELECT p.source, p.source_page::text, f.stored_path FROM payment p"
                + " LEFT JOIN import_file f ON f.id = p.import_file_id WHERE p.id = ?",
                (rs, n) -> new String[] {rs.getString(1), rs.getString(2), rs.getString(3)}, paymentId);
        if (rows.isEmpty()) throw ReviewException.notFound("payment " + paymentId + " not found");
        String[] r = rows.get(0);
        if (!"CHECK_OCR".equals(r[0]) || r[1] == null || r[2] == null) throw ReviewException.notFound(GONE);
        int page = Integer.parseInt(r[1]);
        try {
            if (!slots.tryAcquire(5, TimeUnit.SECONDS)) {
                throw new ReviewException(503, "BUSY", "too many images are being prepared, try again in a moment");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ReviewException(503, "BUSY", "interrupted, try again");
        }
        try {
            byte[] bytes;
            try {
                bytes = uploads.read(r[2]);   // read while holding a slot, so waiting requests do not pile up memory
            } catch (IOException | RuntimeException e) {
                throw ReviewException.notFound(GONE);
            }
            BufferedImage img = isPdf(bytes) ? pdfPage(bytes, page) : singleImage(bytes, page);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (!ImageIO.write(img, "png", out)) throw ReviewException.notFound(GONE);
            img.flush();
            return out.toByteArray();
        } catch (IOException | OcrException | ParseException | RuntimeException e) {
            if (e instanceof ReviewException re) throw re;
            log.warn("check image of payment {} could not be prepared: {}", paymentId, e.toString());
            throw ReviewException.notFound(GONE);
        } finally {
            slots.release();
        }
    }

    private static boolean isPdf(byte[] b) {
        return b.length > 4 && new String(b, 0, 5, StandardCharsets.ISO_8859_1).startsWith("%PDF");
    }

    private static BufferedImage pdfPage(byte[] bytes, int page) throws IOException, ParseException, OcrException {
        try (PDDocument doc = Loader.loadPDF(bytes, "", null, null, IOUtils.createTempFileOnlyStreamCache())) {
            if (doc.isEncrypted() || page < 1 || page > doc.getNumberOfPages()) throw ReviewException.notFound(GONE);
            org.apache.pdfbox.pdmodel.PDPage pg = doc.getPage(page - 1);
            org.apache.pdfbox.pdmodel.common.PDRectangle box = pg.getCropBox();
            PageImages.checkSize(Math.round(box.getWidth() * DPI / 72.0), Math.round(box.getHeight() * DPI / 72.0),
                    "page " + page, VIEWER_MAX_PIXELS);   // rotation swaps the sides, the pixel count is the same
            PDFRenderer renderer = new PDFRenderer(doc);
            renderer.setSubsamplingAllowed(true);
            return CheckOcrPlugin.renderPage(doc, renderer, page - 1, page, DPI, ImageType.RGB);
        }
    }

    private static BufferedImage singleImage(byte[] bytes, int page) throws OcrException {
        if (page != 1) throw ReviewException.notFound(GONE);
        return PageImages.read(bytes, "the image", VIEWER_MAX_PIXELS);
    }
}
