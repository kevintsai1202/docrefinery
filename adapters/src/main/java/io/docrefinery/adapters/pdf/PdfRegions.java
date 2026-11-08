package io.docrefinery.adapters.pdf;

import io.docrefinery.core.doc.BBox;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;

/**
 * 依區塊範圍讀 PDF（本機）：範圍內的文字層（逐行）、整頁文字層（逐行）、範圍裁切圖（PNG）。
 * 給表格 LLM 重建用：讀文字模式送範圍內文字、看圖模式送裁切圖；驗證用整頁文字。
 * 一份文件開一次，用完關閉（文件內多張表共用）。
 */
public final class PdfRegions implements AutoCloseable {

    private final PDDocument document;
    private final PDFRenderer renderer;
    /** 每頁字與座標（延遲讀取）。 */
    private final Map<Integer, List<TextLayerRows.Glyph>> glyphs = new HashMap<>();

    private PdfRegions(PDDocument document) {
        this.document = document;
        this.renderer = new PDFRenderer(document);
    }

    /** 開啟 PDF。 */
    public static PdfRegions open(byte[] pdf) throws IOException {
        return new PdfRegions(Loader.loadPDF(pdf));
    }

    /** 頁數。 */
    public int pageCount() {
        return document.getNumberOfPages();
    }

    /** 範圍內的文字，逐行（同行字詞以空白相接）；沒有文字層時為空清單。 */
    public List<String> lines(int pageNo, BBox box) throws IOException {
        return join(TextLayerRows.rows(TextLayerRows.within(glyphs(pageNo), box)));
    }

    /** 整頁文字，逐行。 */
    public List<String> pageLines(int pageNo) throws IOException {
        return join(TextLayerRows.rows(glyphs(pageNo)));
    }

    /**
     * 裁切範圍的 PNG；長邊縮到不超過 maxSide 像素。
     *
     * @param pad 範圍四周放寬的比例（上方另多放寬兩倍，納入表名與單位）
     */
    public byte[] cropPng(int pageNo, BBox box, int maxSide, double pad) throws IOException {
        PDRectangle page = document.getPage(pageNo - 1).getCropBox();
        double x0 = Math.max(0, box.x0() - pad);
        double y0 = Math.max(0, box.y0() - pad * 2);
        double x1 = Math.min(1, box.x1() + pad);
        double y1 = Math.min(1, box.y1() + pad);
        // 依裁切後的長邊決定解析度：裁切範圍（點）× dpi/72 ≈ maxSide
        double longPts = Math.max((x1 - x0) * page.getWidth(), (y1 - y0) * page.getHeight());
        float dpi = (float) Math.min(300, Math.max(72, maxSide * 72 / longPts));
        BufferedImage full = renderer.renderImageWithDPI(pageNo - 1, dpi, ImageType.RGB);
        int w = full.getWidth();
        int h = full.getHeight();
        int cx = (int) (x0 * w);
        int cy = (int) (y0 * h);
        int cw = Math.max(1, Math.min(w - cx, (int) ((x1 - x0) * w)));
        int ch = Math.max(1, Math.min(h - cy, (int) ((y1 - y0) * h)));
        BufferedImage crop = full.getSubimage(cx, cy, cw, ch);
        double scale = Math.min(1.0, (double) maxSide / Math.max(cw, ch));
        if (scale < 1) {
            BufferedImage resized = new BufferedImage((int) (cw * scale), (int) (ch * scale), BufferedImage.TYPE_INT_RGB);
            resized.getGraphics().drawImage(crop.getScaledInstance(resized.getWidth(), resized.getHeight(),
                    java.awt.Image.SCALE_SMOOTH), 0, 0, null);
            crop = resized;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(crop, "png", out);
        return out.toByteArray();
    }

    private List<TextLayerRows.Glyph> glyphs(int pageNo) throws IOException {
        List<TextLayerRows.Glyph> g = glyphs.get(pageNo);
        if (g == null) {
            g = pageNo < 1 || pageNo > document.getNumberOfPages() ? List.of()
                    : TextLayerRows.pageGlyphs(document, pageNo);
            glyphs.put(pageNo, g);
        }
        return g;
    }

    private static List<String> join(List<List<TextLayerRows.Word>> rows) {
        List<String> out = new ArrayList<>();
        for (List<TextLayerRows.Word> row : rows) {
            out.add(String.join(" ", row.stream().map(TextLayerRows.Word::text).toList()));
        }
        return out;
    }

    @Override
    public void close() throws IOException {
        document.close();
    }
}
