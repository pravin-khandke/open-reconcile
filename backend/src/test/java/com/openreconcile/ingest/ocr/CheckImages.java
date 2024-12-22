package com.openreconcile.ingest.ocr;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Random;
import javax.imageio.ImageIO;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;

/** Draws FICTIONAL checks with Java2D at about 300 DPI (a 6 x 2.75 inch check is 1800 x 825 pixels). */
public final class CheckImages {
    static final int W = 1800;
    static final int H = 825;

    private CheckImages() {}

    /** Writes the sample files of sample-data/checks. Run with the output folder as the only argument. */
    public static void main(String[] args) throws IOException {
        java.nio.file.Path dir = java.nio.file.Path.of(args[0]);
        java.nio.file.Files.createDirectories(dir);
        java.nio.file.Files.write(dir.resolve("us-check.png"), png(us()));
        java.nio.file.Files.write(dir.resolve("indian-cheque.png"), png(indian()));
        java.nio.file.Files.write(dir.resolve("us-checks-3-pages.pdf"), pdf(List.of(us(), usSecond(), blank())));
    }

    /** A US check: $1,250.00, check 5521, dated Sep 28, 2025. */
    public static BufferedImage us() {
        return draw(new Spec("Acme Trading Co", List.of("123 Main Street", "Springfield IL 62704"), "No. 5521",
                "Sep 28, 2025", "Global Supplies Inc", "$1,250.00", "One thousand two hundred fifty and 00/100 Dollars",
                "Memo: Invoice 8841", "=021000021= 1234567890= 5521"));
    }

    /** A second US check with other values: $310.75, check 5522, dated 10/03/2025 (read month first for USD). */
    public static BufferedImage usSecond() {
        return draw(new Spec("Acme Trading Co", List.of("123 Main Street", "Springfield IL 62704"), "No. 5522",
                "10/03/2025", "Blue Fabrics LLC", "$310.75", "Three hundred ten and 75/100 Dollars",
                "Memo: Invoice 8850", "=021000021= 1234567890= 5522"));
    }

    /** An Indian cheque: Rs 1,25,000.00, dated 28/09/2025, with the cheque number only in the MICR band. */
    public static BufferedImage indian() {
        return draw(new Spec("Rao and Sons Trading Pvt Ltd", List.of("Plot 14 MG Road", "Pune 411001"), null,
                "28/09/2025", "Sharma Industries", "Rs. 1,25,000.00", "Rupees One Lakh Twenty Five Thousand Only",
                "For: Invoice 2210", "123456 400002012 000010"));
    }

    /** Blurs and speckles the courtesy amount box of the US check so the amount reads with low confidence. */
    public static BufferedImage lowConfidenceAmount(int blur, int speckles, long seed) {
        BufferedImage img = us();
        int x0 = 1380;
        int y0 = 320;
        int w = 360;
        int h = 90;
        BufferedImage region = img.getSubimage(x0, y0, w, h);
        BufferedImage blurred = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        int k = blur * 2 + 1;
        float[] kernel = new float[k * k];
        java.util.Arrays.fill(kernel, 1f / (k * k));
        new java.awt.image.ConvolveOp(new java.awt.image.Kernel(k, k, kernel), java.awt.image.ConvolveOp.EDGE_NO_OP, null)
                .filter(region, blurred);
        Random rnd = new Random(seed);
        for (int i = 0; i < speckles; i++) {
            int v = rnd.nextBoolean() ? 0 : 255;
            blurred.setRGB(rnd.nextInt(w), rnd.nextInt(h), (v << 16) | (v << 8) | v);
        }
        img.getGraphics().drawImage(blurred, x0, y0, null);
        return img;
    }

    /** The US check drawn in pale gray on a gray background (a binarizing step still reads it). */
    public static BufferedImage lowContrast() {
        BufferedImage img = us();
        Graphics2D g = img.createGraphics();
        g.setColor(new Color(235, 235, 235, 190));
        g.fillRect(0, 0, W, H);
        g.dispose();
        return img;
    }

    /** The US check with heavy speckle noise and a blur. */
    public static BufferedImage noisy(long seed) {
        BufferedImage img = us();
        Random rnd = new Random(seed);
        for (int i = 0; i < 90_000; i++) {
            int x = rnd.nextInt(W);
            int y = rnd.nextInt(H);
            int v = rnd.nextBoolean() ? 0 : 255;
            int rgb = (v << 16) | (v << 8) | v;
            for (int dx = 0; dx < 3; dx++) {
                for (int dy = 0; dy < 3; dy++) {
                    if (x + dx < W && y + dy < H) img.setRGB(x + dx, y + dy, rgb);
                }
            }
        }
        return img;
    }

    /** The US check turned by a few degrees. */
    public static BufferedImage rotated(double degrees) {
        BufferedImage src = us();
        BufferedImage out = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, W, H);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(src, AffineTransform.getRotateInstance(Math.toRadians(degrees), W / 2.0, H / 2.0), null);
        g.dispose();
        return out;
    }

    public static BufferedImage blank() {
        BufferedImage img = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, W, H);
        g.dispose();
        return img;
    }

    public record Spec(String payer, List<String> address, String number, String date, String payee, String amount,
                String legal, String memo, String micr) {}

    public static BufferedImage draw(Spec s) {
        BufferedImage img = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, W, H);
        g.setColor(Color.BLACK);
        g.setStroke(new BasicStroke(3));
        Font sans = new Font(Font.SANS_SERIF, Font.PLAIN, 46);
        g.setFont(sans.deriveFont(Font.BOLD));
        g.drawString(s.payer(), 60, 90);
        g.setFont(sans);
        int y = 145;
        for (String a : s.address()) {
            g.drawString(a, 60, y);
            y += 52;
        }
        if (s.number() != null) {
            FontMetrics fm = g.getFontMetrics();
            g.drawString(s.number(), W - 60 - fm.stringWidth(s.number()), 90);
        }
        g.drawString("Date " + s.date(), 1150, 235);
        g.drawLine(1150, 245, 1740, 245);
        g.drawString("Pay to the order of " + s.payee(), 60, 380);
        g.drawLine(60, 392, 1300, 392);
        g.drawRect(1380, 320, 360, 90);
        g.setFont(sans.deriveFont(Font.BOLD, 44f));
        g.drawString(s.amount(), 1395, 382);
        g.setFont(sans);
        g.drawString(s.legal(), 60, 470);
        g.drawLine(60, 482, 1740, 482);
        g.drawString(s.memo(), 60, 650);
        g.drawLine(1100, 640, 1740, 640);
        g.setFont(new Font(Font.MONOSPACED, Font.BOLD, 52));
        g.drawString(s.micr(), 100, 770);
        g.dispose();
        return img;
    }

    public static byte[] png(BufferedImage img) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(img, "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public static byte[] jpeg(BufferedImage img) {
        try {
            BufferedImage rgb = new BufferedImage(img.getWidth(), img.getHeight(), BufferedImage.TYPE_INT_RGB);
            Graphics2D g = rgb.createGraphics();
            g.drawImage(img, 0, 0, null);
            g.dispose();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(rgb, "jpg", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A PDF with one image page per check. Each page is the check scaled to 6 x 2.75 inch (432 x 198 pt). */
    public static byte[] pdf(List<BufferedImage> pages) {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (BufferedImage img : pages) {
                PDPage page = new PDPage(new PDRectangle(432, 198));
                doc.addPage(page);
                PDImageXObject x = LosslessFactory.createFromImage(doc, img);
                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    cs.drawImage(x, 0, 0, 432, 198);
                }
            }
            doc.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A PDF made of {@code count} empty pages, as small as possible. */
    public static byte[] blankPdf(int count) {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (int i = 0; i < count; i++) doc.addPage(new PDPage(new PDRectangle(50, 50)));
            doc.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
