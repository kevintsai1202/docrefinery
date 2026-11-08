package io.docrefinery.adapters.text;

import com.github.houbb.opencc4j.util.ZhTwConverterUtil;
import io.docrefinery.core.doc.Block;
import io.docrefinery.core.doc.ImageBlock;
import io.docrefinery.core.doc.Page;
import io.docrefinery.core.doc.TableBlock;
import io.docrefinery.core.doc.TableCell;
import io.docrefinery.core.doc.TextBlock;
import io.docrefinery.core.doc.UnifiedDoc;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * OCR 文字簡轉繁（台灣用字，opencc4j）。
 *
 * <p>docling-serve 預設的 RapidOCR（PP-OCRv6）以簡體中文為主，掃描檔會出現「数、别、龄」等簡體字；
 * 映像沒有可用的繁中模型（tesseract chi_tra、EasyOCR ch_tra 實測準確率都遠低於 RapidOCR，見 scripts/ocr-benchmark.py）。
 * 因此保留 RapidOCR，事後轉繁。
 *
 * <p><b>只處理指定的頁（掃描頁）</b>：有文字層的頁面不是 OCR 產生的，原文就是正確的，不轉換，
 * 避免把原文中合法的字改掉。轉換只修正簡體字，不會修正 OCR 的錯字與數字誤讀（交給清洗階段的驗證規則）。
 */
public final class OcrTextNormalizer {

    /**
     * 轉換器會改成台灣異體、但本來就是正確繁體的字：保留原字（例：主計總處報告用「占」比率、「台」北、勞動部用「雇」主）。
     */
    private static final Set<Character> KEEP = Set.of('占', '台', '雇');

    private OcrTextNormalizer() {
    }

    /**
     * 把指定頁的文字（段落、表格儲存格、表名、圖說、圖內文字）轉成繁體。
     *
     * @param doc          文件
     * @param scannedPages 要轉換的頁碼（1 起）；空集合時回傳原物件
     */
    public static UnifiedDoc toTraditional(UnifiedDoc doc, Set<Integer> scannedPages) {
        if (scannedPages.isEmpty()) {
            return doc;
        }
        List<Page> pages = new ArrayList<>();
        for (Page page : doc.pages()) {
            if (!scannedPages.contains(page.pageNo())) {
                pages.add(page);
                continue;
            }
            List<Block> blocks = page.blocks().stream().map(OcrTextNormalizer::convert).toList();
            pages.add(page.withBlocks(blocks));
        }
        return new UnifiedDoc(doc.schemaVersion(), doc.sourceName(), doc.sourceSha256(), doc.engine(),
                doc.parsedAt(), pages, doc.issues());
    }

    /** 轉換單一區塊的文字欄位，其餘不變。 */
    private static Block convert(Block block) {
        return switch (block) {
            case TextBlock t -> new TextBlock(t.id(), t.pageNo(), t.bbox(), t.furniture(), t.role(),
                    text(t.text()), t.level());
            case TableBlock t -> new TableBlock(t.id(), t.pageNo(), t.bbox(), t.furniture(), t.numRows(),
                    t.numCols(), t.cells().stream().map(c -> new TableCell(c.row(), c.col(), c.rowSpan(),
                    c.colSpan(), text(c.text()), c.columnHeader(), c.rowHeader())).toList(),
                    text(t.caption()), t.html());
            case ImageBlock i -> new ImageBlock(i.id(), i.pageNo(), i.bbox(), i.furniture(), i.mimeType(),
                    i.dataBase64(), i.sourceRef(), text(i.caption()),
                    i.innerTexts().stream().map(OcrTextNormalizer::text).toList(), i.pictureClass(),
                    i.pictureClassConfidence());
        };
    }

    /**
     * 轉繁並還原 {@link #KEEP} 中的原字。轉換前後長度相同時逐字還原；長度不同（極少見）則直接用轉換結果。
     */
    public static String text(String s) {
        if (s == null || s.isEmpty()) {
            return s;
        }
        String converted = ZhTwConverterUtil.toTraditional(s);
        if (converted.length() != s.length()) {
            return converted;
        }
        char[] out = converted.toCharArray();
        for (int i = 0; i < out.length; i++) {
            if (KEEP.contains(s.charAt(i))) {
                out[i] = s.charAt(i);
            }
        }
        return new String(out);
    }
}
