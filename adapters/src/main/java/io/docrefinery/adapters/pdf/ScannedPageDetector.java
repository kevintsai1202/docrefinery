package io.docrefinery.adapters.pdf;

import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.Set;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;

/**
 * 找出 PDF 中沒有文字層的頁（掃描或影像頁）。這些頁的文字由 OCR 產生，才需要簡轉繁等 OCR 後處理。
 */
public final class ScannedPageDetector {

    /** 一頁可抽出的非空白字元少於此數即視為掃描頁（頁碼等零星文字不算文字層）。 */
    static final int MIN_TEXT_CHARS = 20;

    private ScannedPageDetector() {
    }

    /**
     * 回傳掃描頁的頁碼（1 起，遞增）。非 PDF、損毀或加密無法開啟時回傳空集合。
     *
     * @param content PDF 內容
     */
    public static Set<Integer> scannedPages(byte[] content) {
        Set<Integer> scanned = new LinkedHashSet<>();
        if (!PdfPageCounter.isPdf(content)) {
            return scanned;
        }
        try (PDDocument doc = Loader.loadPDF(content)) {
            PDFTextStripper stripper = new PDFTextStripper();
            for (int p = 1; p <= doc.getNumberOfPages(); p++) {
                stripper.setStartPage(p);
                stripper.setEndPage(p);
                String text = stripper.getText(doc);
                long chars = text.codePoints().filter(c -> !Character.isWhitespace(c)).count();
                if (chars < MIN_TEXT_CHARS) {
                    scanned.add(p);
                }
            }
        } catch (IOException e) {
            return Set.of();
        }
        return scanned;
    }
}
