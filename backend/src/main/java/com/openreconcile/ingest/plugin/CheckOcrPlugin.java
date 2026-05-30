package com.openreconcile.ingest.plugin;

import com.openreconcile.admin.SettingKey;
import com.openreconcile.admin.SettingsService;
import com.openreconcile.ingest.ocr.CheckExtractor;
import com.openreconcile.ingest.ocr.CheckFields;
import com.openreconcile.ingest.ocr.CheckReadResult;
import com.openreconcile.ingest.ocr.ExtractionHints;
import com.openreconcile.ingest.ocr.OcrEngine;
import com.openreconcile.ingest.ocr.OcrException;
import com.openreconcile.ingest.ocr.OcrRouter;
import com.openreconcile.ingest.ocr.OcrService;
import com.openreconcile.ingest.ocr.PageImages;
import com.openreconcile.ingest.ocr.TesseractCheckEngine;
import com.openreconcile.plugin.api.Direction;
import com.openreconcile.plugin.api.FileSample;
import com.openreconcile.plugin.api.FileTypePlugin;
import com.openreconcile.plugin.api.ParseContext;
import com.openreconcile.plugin.api.ParseException;
import com.openreconcile.plugin.api.ParseResult;
import com.openreconcile.plugin.api.PaymentRecord;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Built-in plugin that reads checks from scanned images and PDFs with OCR. One check per page: every page
 * of a PDF (rendered at 300 DPI, one page at a time) or the single image of an image file gives one payment.
 *
 * <p>The page reader is chosen by the {@code OCR_ENGINE} setting through {@link OcrRouter}: the built-in
 * Tesseract 5 route runs locally with no per page AI cost, while the AI route sends the page image to the
 * configured Spring AI vision model. Both routes produce the same attributes ({@code ocr.engine},
 * {@code ocr.confidence.<field>}, {@code ocr.low.<field>}, {@code ocr.page}, {@code ocr.micr}).
 *
 * <p>Nothing here is trusted to be right. Every record goes through human review like any other import, and
 * every field carries its confidence in the record attributes.
 *
 * <p>A page whose amount or date cannot be read never fails the file and never gets a guessed value. It
 * becomes a record with direction UNKNOWN and {@code ocr.manual_entry=true} (amount 0.00 when the amount is
 * missing), which the importer stores as UNMATCHED, not proposable and "needs manual entry". Every payment
 * row needs a date, so a missing date is filled with today's date (UTC) as a stand in. That placeholder is
 * flagged {@code ocr.low.date} and never takes part in a duplicate key or in matching.
 *
 * <p>Limits for untrusted files: images above 50 megapixels or 25,000 pixels on a side, PDFs of more than
 * {@value #MAX_PAGES} pages, encrypted PDFs and PDFs that embed an oversized image are refused with a clear
 * message. A file fails when {@value #MAX_CONSECUTIVE_TIMEOUTS} pages in a row time out, or when its OCR time budget
 * (30 minutes) is used up.
 */
@Component
public class CheckOcrPlugin implements FileTypePlugin {
    static final String ID = "check-ocr";
    static final int MAX_PAGES = 500;
    private static final int RENDER_DPI = 300;
    private static final int MAX_PAYER = 255;
    private static final int MAX_NARRATION = 1000;
    private static final List<String> TYPES = List.of(".pdf", ".png", ".jpg", ".jpeg", ".tif", ".tiff");

    /** Most consecutive pages that may time out before the whole file is failed. */
    static final int MAX_CONSECUTIVE_TIMEOUTS = 3;
    private static final int MAX_FORM_DEPTH = 8;
    private static final int MAX_RESOURCES_VISITED = 10_000;

    private volatile long fileBudgetMillis = 30L * 60 * 1000;
    private volatile Clock clock = Clock.systemUTC();

    /** Total OCR time one file may use. Tests shorten it. */
    void setFileBudgetMillis(long millis) {
        this.fileBudgetMillis = millis;
    }

    /** The clock for the placeholder date of a page whose date cannot be read. Tests replace it. */
    void setClock(Clock clock) {
        this.clock = clock;
    }

    /** Time and timeout bookkeeping of one file. */
    private static final class Run {
        final long deadlineNanos;
        final long budgetMillis;
        int consecutiveTimeouts;

        Run(long budgetMillis) {
            this.budgetMillis = budgetMillis;
            this.deadlineNanos = System.nanoTime() + budgetMillis * 1_000_000L;
        }
    }

    private final OcrRouter router;
    private final SettingsService settings;

    @Autowired
    public CheckOcrPlugin(OcrRouter router, SettingsService settings) {
        this.router = router;
        this.settings = settings;
    }

    /** The local Tesseract route only, for tests that build the plugin without the AI route. */
    CheckOcrPlugin(OcrService ocr, CheckExtractor extractor, SettingsService settings) {
        this(new OcrRouter(settings, java.util.Map.<OcrEngine, com.openreconcile.ingest.ocr.CheckOcrEngine>of(
                OcrEngine.TESSERACT, new TesseractCheckEngine(ocr, extractor))), settings);
    }

    @Override public String id() { return ID; }
    @Override public String name() { return "Check images and PDFs (OCR)"; }
    @Override public String version() { return "1.0.0"; }
    @Override public List<String> fileTypes() { return TYPES; }

    @Override
    public boolean supports(FileSample sample) {
        String name = sample.filename().toLowerCase(Locale.ROOT);
        for (String t : TYPES) {
            if (name.endsWith(t)) return true;
        }
        return isPdf(sample.firstBytes()) || isImage(sample.firstBytes());
    }

    private static boolean isPdf(byte[] b) {
        return b.length >= 5 && b[0] == '%' && b[1] == 'P' && b[2] == 'D' && b[3] == 'F' && b[4] == '-';
    }

    private static boolean isImage(byte[] b) {
        if (b.length >= 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') return true;
        if (b.length >= 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) return true;
        if (b.length >= 4 && b[0] == 'I' && b[1] == 'I' && b[2] == 0x2A && b[3] == 0) return true;
        return b.length >= 4 && b[0] == 'M' && b[1] == 'M' && b[2] == 0 && b[3] == 0x2A;
    }

    @Override
    public ParseResult parse(InputStream in, ParseContext ctx) throws ParseException {
        String reason = router.unavailableReason();
        if (reason != null) throw new ParseException("OCR engine not available: " + reason);
        String engine = router.selected().name();
        byte[] bytes;
        try {
            bytes = in.readAllBytes();
        } catch (IOException e) {
            throw new ParseException("the file could not be read", 0, e);
        }
        String currency = ctx.option("currency");
        if (currency == null || currency.isBlank()) currency = settings.get(SettingKey.DEFAULT_CURRENCY);
        ExtractionHints hints = new ExtractionHints(currency, settings.getDecimal(SettingKey.OCR_LOW_CONFIDENCE).doubleValue());
        List<PaymentRecord> payments = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        Run run = new Run(fileBudgetMillis);
        if (isPdf(bytes)) {
            readPdf(bytes, hints, payments, warnings, run, engine);
        } else {
            BufferedImage img;
            try {
                img = PageImages.read(bytes, "the image");
            } catch (OcrException e) {
                throw new ParseException(e.getMessage(), 0, e);
            }
            payments.add(readPage(img, 1, hints, warnings, run, engine));
        }
        return new ParseResult(payments, null, null, warnings);
    }

    private void readPdf(byte[] bytes, ExtractionHints hints, List<PaymentRecord> payments, List<String> warnings,
                         Run run, String engine) throws ParseException {
        try (PDDocument doc = Loader.loadPDF(bytes, "", null, null, IOUtils.createTempFileOnlyStreamCache())) {
            if (doc.isEncrypted()) throw new ParseException("the PDF is encrypted, remove the protection and upload it again");
            int pages = doc.getNumberOfPages();
            if (pages == 0) throw new ParseException("the PDF has no pages");
            if (pages > MAX_PAGES) {
                throw new ParseException("the PDF has " + pages + " pages, the limit is " + MAX_PAGES + " pages per file");
            }
            PDFRenderer renderer = new PDFRenderer(doc);
            renderer.setSubsamplingAllowed(true);
            for (int i = 0; i < pages; i++) {
                int pageNo = i + 1;
                BufferedImage img = renderPage(doc, renderer, i, pageNo, RENDER_DPI, ImageType.GRAY);
                payments.add(readPage(img, pageNo, hints, warnings, run, engine));
                img.flush();   // never hold more than one rendered page
            }
        } catch (InvalidPasswordException e) {
            throw new ParseException("the PDF is password protected, remove the protection and upload it again", 0, e);
        } catch (IOException | RuntimeException e) {
            throw new ParseException("the PDF is corrupt or cannot be read", 0, e);
        }
    }

    /**
     * Renders one PDF page after the size limits were checked (page size at this DPI, embedded images). Shared
     * with the review screen, which shows a check page at a lower DPI.
     */
    public static BufferedImage renderPage(PDDocument doc, PDFRenderer renderer, int index, int pageNo, int dpi,
                                           ImageType type) throws ParseException {
        try {
            PDPage page = doc.getPage(index);
            PDRectangle box = page.getCropBox();
            boolean sideways = page.getRotation() % 180 != 0;
            double wPt = sideways ? box.getHeight() : box.getWidth();
            double hPt = sideways ? box.getWidth() : box.getHeight();
            try {
                PageImages.checkSize(Math.round(wPt * dpi / 72.0), Math.round(hPt * dpi / 72.0), "page " + pageNo);
            } catch (OcrException e) {
                throw new ParseException(e.getMessage());
            }
            checkEmbeddedImages(page.getResources(), pageNo, 0, new IdentityHashMap<>());
            return renderer.renderImageWithDPI(index, dpi, type);
        } catch (IOException | RuntimeException e) {
            throw new ParseException("page " + pageNo + " could not be rendered, the PDF may be corrupt", 0, e);
        } catch (OutOfMemoryError e) {
            throw new ParseException("page " + pageNo + " is too large to process", 0, null);
        }
    }

    /**
     * A small page can hold an image that declares a huge size in its header and compresses to a few bytes.
     * Every image XObject of the page, and of the form XObjects inside it (depth limited, each visited once),
     * is checked with the same limits as an uploaded image before anything is rendered. Inline images and
     * patterns are not walked: PDFBox subsampling bounds the cost of those.
     */
    private static void checkEmbeddedImages(PDResources res, int pageNo, int depth, IdentityHashMap<Object, Boolean> seen)
            throws ParseException, IOException {
        if (res == null || depth > MAX_FORM_DEPTH) return;
        for (org.apache.pdfbox.cos.COSName name : res.getXObjectNames()) {
            if (seen.size() > MAX_RESOURCES_VISITED) return;
            PDXObject x = res.getXObject(name);
            if (x == null || seen.put(x.getCOSObject(), Boolean.TRUE) != null) continue;
            if (x instanceof PDImageXObject img) {
                try {
                    PageImages.checkSize(img.getWidth(), img.getHeight(), "an image on page " + pageNo);
                } catch (OcrException e) {
                    throw new ParseException(e.getMessage());
                }
            } else if (x instanceof PDFormXObject form) {
                checkEmbeddedImages(form.getResources(), pageNo, depth + 1, seen);
            }
        }
    }

    private PaymentRecord readPage(BufferedImage img, int pageNo, ExtractionHints hints, List<String> warnings, Run run,
                                   String engine) throws ParseException {
        if (System.nanoTime() > run.deadlineNanos) {
            throw new ParseException("the OCR time budget of " + Math.max(1, run.budgetMillis / 60_000)
                    + " minutes ran out at page " + pageNo + ", the file was not imported");
        }
        CheckReadResult result;
        try {
            result = router.read(img, hints);
            run.consecutiveTimeouts = 0;
        } catch (OcrException e) {
            if (e.getMessage() != null && e.getMessage().startsWith("OCR engine not available")) {
                throw new ParseException(e.getMessage(), 0, e);
            }
            if (e.isTimeout() && ++run.consecutiveTimeouts >= MAX_CONSECUTIVE_TIMEOUTS) {
                throw new ParseException("OCR timed out on " + run.consecutiveTimeouts + " pages in a row (up to page "
                        + pageNo + "), the file was not imported");
            }
            if (!e.isTimeout()) run.consecutiveTimeouts = 0;
            warnings.add("page " + pageNo + ": " + e.getMessage() + ", enter the check by hand");
            result = new CheckReadResult(new CheckFields(null, null, null, null, null, Map.of(),
                    new TreeSet<>(List.of("payer", "amount", "date", "chequeNo", "micr")), List.of()), null);
        }
        return toRecord(result.fields(), result.memo(), pageNo, hints, warnings, engine);
    }

    private PaymentRecord toRecord(CheckFields f, String memo, int pageNo, ExtractionHints hints, List<String> warnings,
                                   String engine) {
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("ocr.page", String.valueOf(pageNo));
        attrs.put("ocr.engine", engine);
        for (Map.Entry<String, Double> e : new java.util.TreeMap<>(f.fieldConfidence()).entrySet()) {
            attrs.put("ocr.confidence." + e.getKey(), BigDecimal.valueOf(e.getValue()).setScale(4, RoundingMode.HALF_UP).toPlainString());
        }
        for (String field : new TreeSet<>(f.lowConfidenceFields())) attrs.put("ocr.low." + field, "true");
        if (f.micr() != null) attrs.put("ocr.micr", f.micr());

        // An unreadable amount or date is never guessed: the page waits for a reviewer to type it in.
        boolean manual = f.amount() == null || f.date() == null;
        if (manual) attrs.put("ocr.manual_entry", "true");
        // Every payment row needs a date. The placeholder is only a stand in and never part of a duplicate key.
        LocalDate date = f.date() == null ? LocalDate.now(clock) : f.date();

        String narration = narration(f.micr(), memo);
        String payer = f.payer() == null ? null : cap(f.payer(), MAX_PAYER);
        PaymentRecord record = new PaymentRecord(f.amount() == null ? BigDecimal.ZERO.setScale(2) : f.amount(), hints.currency(), date, null,
                null, f.chequeNo(), narration, payer, manual ? Direction.UNKNOWN : Direction.CREDIT, false, null, "CHECK", attrs);

        for (String w : f.warnings()) warnings.add("page " + pageNo + ": " + w);
        if (f.amount() == null) {
            warnings.add("page " + pageNo + ": the amount could not be read, it needs manual entry");
        } else if (f.date() == null) {
            warnings.add("page " + pageNo + ": the date could not be read, it needs manual entry");
        } else if (!f.lowConfidenceFields().isEmpty()) {
            warnings.add("page " + pageNo + ": please check " + String.join(", ", new TreeSet<>(f.lowConfidenceFields())));
        }
        return record;
    }

    private static String narration(String micr, String memo) {
        StringBuilder sb = new StringBuilder();
        if (micr != null) sb.append("MICR ").append(micr);
        if (memo != null) {
            if (sb.length() > 0) sb.append(" | ");
            sb.append("Memo ").append(memo);
        }
        return sb.length() == 0 ? null : cap(sb.toString(), MAX_NARRATION);
    }

    private static String cap(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
