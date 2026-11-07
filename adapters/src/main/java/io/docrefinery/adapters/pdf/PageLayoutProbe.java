package io.docrefinery.adapters.pdf;

import java.awt.geom.Point2D;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.contentstream.PDFStreamEngine;
import org.apache.pdfbox.contentstream.operator.DrawObject;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.contentstream.operator.state.Concatenate;
import org.apache.pdfbox.contentstream.operator.state.Restore;
import org.apache.pdfbox.contentstream.operator.state.Save;
import org.apache.pdfbox.contentstream.operator.state.SetGraphicsStateParameters;
import org.apache.pdfbox.contentstream.operator.state.SetMatrix;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.util.Matrix;

/**
 * 逐頁版面探測（一次 PDFBox 掃描）：文字層字數與最大影像覆蓋率，用來決定每頁要不要 OCR。
 *
 * <ul>
 *   <li>全頁影像＋文字層足夠（USPTO 等「掃描後附隱藏文字層」的檔案）：不 OCR，直接用文字層。
 *       實測 OCR 會把雙欄拼錯且慢 3.5 倍（2026-11-07，US07869853）。</li>
 *   <li>原生 PDF（有文字層、沒有全頁影像）：照舊 OCR，圖表等影像區塊內的文字才辨識得到。</li>
 *   <li>文字層不足（真正的掃描頁、專利圖式頁）：OCR。</li>
 * </ul>
 */
public final class PageLayoutProbe {

    /** 影像覆蓋頁面達此比例視為全頁影像（掃描頁）。 */
    static final double FULL_PAGE_COVERAGE = 0.9;
    /** 一頁非空白字元少於此數視為沒有文字層（與 ScannedPageDetector 相同：頁碼等零星文字不算）。 */
    static final int MIN_TEXT_LAYER_CHARS = 20;

    /**
     * 一頁的版面量測。
     *
     * @param pageNo        頁碼（1 起）
     * @param textChars     文字層非空白字元數
     * @param imageCoverage 單一影像覆蓋頁面的最大比例（0～1）
     */
    public record PageLayout(int pageNo, int textChars, double imageCoverage) {

        /**
         * 是否需要 OCR。
         *
         * @param minTextLayerChars 全頁影像頁的文字層至少要有幾個字，才信任文字層而不 OCR
         */
        public boolean needsOcr(int minTextLayerChars) {
            return !(imageCoverage >= FULL_PAGE_COVERAGE && textChars >= minTextLayerChars);
        }
    }

    private PageLayoutProbe() {
    }

    /** 探測每一頁；非 PDF、損毀或加密無法開啟時回傳空清單（呼叫端一律 OCR）。 */
    public static List<PageLayout> probe(byte[] content) {
        List<PageLayout> out = new ArrayList<>();
        if (!PdfPageCounter.isPdf(content)) {
            return out;
        }
        try (PDDocument doc = Loader.loadPDF(content)) {
            PDFTextStripper stripper = new PDFTextStripper();
            for (int p = 1; p <= doc.getNumberOfPages(); p++) {
                stripper.setStartPage(p);
                stripper.setEndPage(p);
                int chars = (int) stripper.getText(doc).codePoints().filter(c -> !Character.isWhitespace(c)).count();
                PDPage page = doc.getPage(p - 1);
                out.add(new PageLayout(p, chars, ImageCoverage.of(page)));
            }
        } catch (IOException | RuntimeException e) {
            return List.of();
        }
        return out;
    }

    /** 沒有文字層的頁（OCR 文字的簡轉繁只套用在這些頁）。 */
    public static Set<Integer> scannedPages(List<PageLayout> pages) {
        Set<Integer> s = new LinkedHashSet<>();
        pages.stream().filter(p -> p.textChars() < MIN_TEXT_LAYER_CHARS).forEach(p -> s.add(p.pageNo()));
        return s;
    }

    /** 走過頁面內容，記錄每個影像繪製時的實際大小（以目前轉換矩陣換算），取最大覆蓋率。 */
    private static final class ImageCoverage extends PDFStreamEngine {
        private final double pageArea;
        private double max;

        private ImageCoverage(PDRectangle box) {
            this.pageArea = Math.max(1, box.getWidth() * box.getHeight());
            addOperator(new Concatenate(this));
            addOperator(new DrawObject(this));
            addOperator(new SetGraphicsStateParameters(this));
            addOperator(new Save(this));
            addOperator(new Restore(this));
            addOperator(new SetMatrix(this));
        }

        static double of(PDPage page) throws IOException {
            ImageCoverage engine = new ImageCoverage(page.getCropBox());
            engine.processPage(page);
            return Math.min(1.0, engine.max);
        }

        @Override
        protected void processOperator(Operator operator, List<COSBase> operands) throws IOException {
            if ("Do".equals(operator.getName()) && !operands.isEmpty() && operands.get(0) instanceof COSName name) {
                PDXObject xobject = getResources().getXObject(name);
                if (xobject instanceof PDImageXObject) {
                    Matrix ctm = getGraphicsState().getCurrentTransformationMatrix();
                    Point2D.Float a = ctm.transformPoint(0, 0);
                    Point2D.Float b = ctm.transformPoint(1, 1);
                    double area = Math.abs((b.x - a.x) * (b.y - a.y));
                    max = Math.max(max, area / pageArea);
                    return;
                }
            }
            super.processOperator(operator, operands);
        }
    }
}
