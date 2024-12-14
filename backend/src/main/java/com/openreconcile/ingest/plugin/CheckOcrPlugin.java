package com.openreconcile.ingest.plugin;

import com.openreconcile.admin.SettingKey;
import com.openreconcile.admin.SettingsService;
import com.openreconcile.ingest.ocr.CheckExtractor;
import com.openreconcile.ingest.ocr.CheckFields;
import com.openreconcile.ingest.ocr.ExtractionHints;
import com.openreconcile.ingest.ocr.OcrException;
import com.openreconcile.ingest.ocr.OcrResult;
import com.openreconcile.ingest.ocr.OcrService;
import com.openreconcile.ingest.ocr.PageImages;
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
import java.time.LocalDate;
import java.util.ArrayList;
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
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.springframework.stereotype.Component;

/**
 * Built-in plugin that reads checks from scanned images and PDFs with OCR. One check per page: every page
 * of a PDF (rendered at 300 DPI, one page at a time) or the single image of an image file gives one payment.
 *
 * <p>Nothing here is trusted to be right. Every record goes through human review like any other import, and
 * every field carries its confidence in the record attributes ({@code ocr.confidence.<field>},
 * {@code ocr.low.<field>}, {@code ocr.page}, {@code ocr.micr}).
 *
 * <p>A page whose amount cannot be read never fails the file and never gets a guessed amount. It becomes a
 * record with amount 0.00, direction UNKNOWN and {@code ocr.manual_entry=true}, which the importer stores as
 * UNMATCHED and "needs manual entry". A date that cannot be read is replaced by the day of the import and
 * flagged {@code ocr.low.date}, because every payment needs a date.
 *
 * <p>Limits for untrusted files: images above 50 megapixels or 25,000 pixels on a side, PDFs of more than
 * {@value #MAX_PAGES} pages and encrypted PDFs are refused with a clear message.
 */
@Component
public class CheckOcrPlugin implements FileTypePlugin {
    static final String ID = "check-ocr";
    static final int MAX_PAGES = 500;
    private static final int RENDER_DPI = 300;
    private static final int MAX_PAYER = 255;
    private static final int MAX_NARRATION = 1000;
    private static final List<String> TYPES = List.of(".pdf", ".png", ".jpg", ".jpeg", ".tif", ".tiff");

    private final OcrService ocr;
    private final CheckExtractor extractor;
    private final SettingsService settings;

    public CheckOcrPlugin(OcrService ocr, CheckExtractor extractor, SettingsService settings) {
        this.ocr = ocr;
        this.extractor = extractor;
        this.settings = settings;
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
        String reason = ocr.unavailableReason();
        if (reason != null) throw new ParseException("OCR engine not available: " + reason);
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
        if (isPdf(bytes)) {
            readPdf(bytes, hints, payments, warnings);
        } else {
            BufferedImage img;
            try {
                img = PageImages.read(bytes, "the image");
            } catch (OcrException e) {
                throw new ParseException(e.getMessage(), 0, e);
            }
            payments.add(readPage(img, 1, hints, warnings));
        }
        return new ParseResult(payments, null, null, warnings);
    }

    private void readPdf(byte[] bytes, ExtractionHints hints, List<PaymentRecord> payments, List<String> warnings)
            throws ParseException {
        try (PDDocument doc = Loader.loadPDF(bytes, "", null, null, IOUtils.createTempFileOnlyStreamCache())) {
            if (doc.isEncrypted()) throw new ParseException("the PDF is encrypted, remove the protection and upload it again");
            int pages = doc.getNumberOfPages();
            if (pages == 0) throw new ParseException("the PDF has no pages");
            if (pages > MAX_PAGES) {
                throw new ParseException("the PDF has " + pages + " pages, the limit is " + MAX_PAGES + " pages per file");
            }
            PDFRenderer renderer = new PDFRenderer(doc);
            for (int i = 0; i < pages; i++) {
                int pageNo = i + 1;
                BufferedImage img = renderPage(doc, renderer, i, pageNo);
                payments.add(readPage(img, pageNo, hints, warnings));
                img.flush();   // never hold more than one rendered page
            }
        } catch (InvalidPasswordException e) {
            throw new ParseException("the PDF is password protected, remove the protection and upload it again", 0, e);
        } catch (IOException | RuntimeException e) {
            throw new ParseException("the PDF is corrupt or cannot be read", 0, e);
        }
    }

    private static BufferedImage renderPage(PDDocument doc, PDFRenderer renderer, int index, int pageNo)
            throws ParseException {
        try {
            PDPage page = doc.getPage(index);
            PDRectangle box = page.getCropBox();
            boolean sideways = page.getRotation() % 180 != 0;
            double wPt = sideways ? box.getHeight() : box.getWidth();
            double hPt = sideways ? box.getWidth() : box.getHeight();
            try {
                PageImages.checkSize(Math.round(wPt * RENDER_DPI / 72.0), Math.round(hPt * RENDER_DPI / 72.0), "page " + pageNo);
            } catch (OcrException e) {
                throw new ParseException(e.getMessage());
            }
            return renderer.renderImageWithDPI(index, RENDER_DPI, ImageType.GRAY);
        } catch (IOException | RuntimeException e) {
            throw new ParseException("page " + pageNo + " could not be rendered, the PDF may be corrupt", 0, e);
        } catch (OutOfMemoryError e) {
            throw new ParseException("page " + pageNo + " is too large to process", 0, null);
        }
    }

    private PaymentRecord readPage(BufferedImage img, int pageNo, ExtractionHints hints, List<String> warnings)
            throws ParseException {
        OcrResult result;
        try {
            result = ocr.recognize(img);
        } catch (OcrException e) {
            if (e.getMessage() != null && e.getMessage().startsWith("OCR engine not available")) {
                throw new ParseException(e.getMessage(), 0, e);
            }
            warnings.add("page " + pageNo + ": " + e.getMessage() + ", enter the check by hand");
            result = OcrResult.empty();
        }
        CheckFields f = extractor.extract(result, hints);
        String memo = extractor.memo(result);
        return toRecord(f, memo, pageNo, hints, warnings);
    }

    private PaymentRecord toRecord(CheckFields f, String memo, int pageNo, ExtractionHints hints, List<String> warnings) {
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("ocr.page", String.valueOf(pageNo));
        for (Map.Entry<String, Double> e : new java.util.TreeMap<>(f.fieldConfidence()).entrySet()) {
            attrs.put("ocr.confidence." + e.getKey(), BigDecimal.valueOf(e.getValue()).setScale(4, RoundingMode.HALF_UP).toPlainString());
        }
        for (String field : new TreeSet<>(f.lowConfidenceFields())) attrs.put("ocr.low." + field, "true");
        if (f.micr() != null) attrs.put("ocr.micr", f.micr());

        boolean manual = f.amount() == null;
        if (manual) attrs.put("ocr.manual_entry", "true");
        LocalDate date = f.date();
        if (date == null) date = LocalDate.now();

        String narration = narration(f.micr(), memo);
        String payer = f.payer() == null ? null : cap(f.payer(), MAX_PAYER);
        PaymentRecord record = new PaymentRecord(manual ? BigDecimal.ZERO.setScale(2) : f.amount(), hints.currency(), date, null,
                null, f.chequeNo(), narration, payer, manual ? Direction.UNKNOWN : Direction.CREDIT, false, null, "CHECK", attrs);

        for (String w : f.warnings()) warnings.add("page " + pageNo + ": " + w);
        if (manual) {
            warnings.add("page " + pageNo + ": the amount could not be read, it needs manual entry");
        } else if (!f.lowConfidenceFields().isEmpty()) {
            warnings.add("page " + pageNo + ": please check " + String.join(", ", new TreeSet<>(f.lowConfidenceFields())));
        }
        if (f.date() == null) warnings.add("page " + pageNo + ": the date could not be read, the import date is used until it is corrected");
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
