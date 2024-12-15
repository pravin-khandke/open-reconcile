package com.openreconcile.ingest.ocr;

import com.sun.jna.Memory;
import com.sun.jna.Pointer;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.sourceforge.tess4j.ITessAPI;
import net.sourceforge.tess4j.TessAPI;

/**
 * One Tesseract run on the tess4j native API. The standard {@code Tesseract} class cannot be stopped, so this
 * calls the C API directly with a monitor (ETEXT_DESC) that carries a deadline and a cancel callback. Tesseract
 * checks the monitor between words and stops by itself, so a page that runs too long ends the native call and
 * no thread is left behind. A fresh engine handle is created and deleted on every call, so nothing is shared
 * between threads.
 */
final class NativeEngine {
    private static final int RIL_WORD = 3;
    private static final int PAGE_SEG_MODE_SPARSE_TEXT = 11;

    private NativeEngine() {}

    /**
     * The monitor struct of tess4j is shorter than the one in Tesseract 5 (which added progress callbacks after
     * the text array), so Tesseract would read past the end of it. This subclass puts the same fields in a larger
     * block of zeroed memory, which leaves every field that tess4j does not know as null. The deadline field is
     * left at zero (no deadline) because its type changed between versions, the cancel callback does the work.
     */
    private static final class Monitor extends ITessAPI.ETEXT_DESC {
        private final Memory block = new Memory(512);

        Monitor() {
            block.clear();
            useMemory(block);
        }
    }

    /** Reads a gray 8 bit image. Throws {@link OcrException} with the timeout flag when the deadline cuts the run short. */
    static List<OcrWord> read(Path tessdata, String lang, BufferedImage gray, long timeoutMillis) throws OcrException {
        TessAPI api = TessAPI.INSTANCE;
        ITessAPI.TessBaseAPI handle = api.TessBaseAPICreate();
        try {
            if (api.TessBaseAPIInit3(handle, tessdata.toString(), lang) != 0) {
                throw new IllegalStateException("Tesseract could not load the language data");
            }
            api.TessBaseAPISetPageSegMode(handle, PAGE_SEG_MODE_SPARSE_TEXT);
            api.TessBaseAPISetVariable(handle, "user_defined_dpi", "300");
            int w = gray.getWidth();
            int h = gray.getHeight();
            byte[] px = ((DataBufferByte) gray.getRaster().getDataBuffer()).getData();
            ByteBuffer buf = ByteBuffer.allocateDirect(px.length);
            buf.put(px).flip();
            api.TessBaseAPISetImage(handle, buf, w, h, 1, w);

            long deadlineNanos = System.nanoTime() + timeoutMillis * 1_000_000L;
            boolean[] cancelled = new boolean[1];
            Monitor monitor = new Monitor();
            ITessAPI.CANCEL_FUNC cancel = (cancelThis, words) -> {
                boolean over = System.nanoTime() > deadlineNanos;
                if (over) cancelled[0] = true;
                return over;
            };
            monitor.cancel = cancel;   // keep a strong reference for the length of the call
            monitor.cancel_this = null;
            int rc = api.TessBaseAPIRecognize(handle, monitor);
            if (cancelled[0] || System.nanoTime() > deadlineNanos && rc != 0) {
                throw new OcrException("OCR took longer than " + Math.max(1, timeoutMillis / 1000) + " seconds", true, null);
            }
            if (rc != 0) throw new IllegalStateException("Tesseract failed to recognise the page");
            java.lang.ref.Reference.reachabilityFence(cancel);
            return words(api, handle);
        } finally {
            api.TessBaseAPIEnd(handle);
            api.TessBaseAPIDelete(handle);
        }
    }

    private static List<OcrWord> words(TessAPI api, ITessAPI.TessBaseAPI handle) {
        List<OcrWord> out = new ArrayList<>();
        ITessAPI.TessResultIterator ri = api.TessBaseAPIGetIterator(handle);
        if (ri == null) return out;
        try {
            ITessAPI.TessPageIterator pi = api.TessResultIteratorGetPageIterator(ri);
            api.TessPageIteratorBegin(pi);
            do {
                Pointer p = api.TessResultIteratorGetUTF8Text(ri, RIL_WORD);
                if (p == null) continue;
                String text;
                try {
                    text = p.getString(0, "UTF-8").trim();
                } finally {
                    api.TessDeleteText(p);
                }
                if (text.isEmpty()) continue;
                float conf = api.TessResultIteratorConfidence(ri, RIL_WORD);
                IntBuffer l = IntBuffer.allocate(1);
                IntBuffer t = IntBuffer.allocate(1);
                IntBuffer r = IntBuffer.allocate(1);
                IntBuffer b = IntBuffer.allocate(1);
                api.TessPageIteratorBoundingBox(pi, RIL_WORD, l, t, r, b);
                out.add(new OcrWord(text, conf < 0 ? 0 : conf / 100.0, l.get(0), t.get(0), r.get(0) - l.get(0), b.get(0) - t.get(0)));
            } while (api.TessPageIteratorNext(pi, RIL_WORD) == 1);
        } finally {
            api.TessResultIteratorDelete(ri);
        }
        return out;
    }
}
