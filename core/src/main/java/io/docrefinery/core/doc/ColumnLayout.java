package io.docrefinery.core.doc;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 一頁的欄位版面（1.4 版新增）：多欄頁記錄每欄的左右範圍，供檢視時大致還原原本的分欄。
 * 區塊屬於哪一欄不另存，由 {@link #columnOf(BBox)} 依區塊 bbox 推得。單欄頁不建立（{@link Page#layout()} 為 null）。
 *
 * @param columns 各欄的左右範圍（0..1 比例），由左而右
 */
public record ColumnLayout(List<Column> columns) {

    /** 寬度超過頁寬此比例的區塊視為跨欄（標題、全寬表格）。 */
    static final double SPANNING_WIDTH = 0.55;
    /** x 範圍須重疊超過此值才併成同一欄（只碰到邊的不算：專利兩欄之間夾著一排行號）。 */
    private static final double X_TOLERANCE = 0.002;
    /** 寬度小於此比例、又不落在任何欄內的區塊（欄間行號等）：沿用前一個區塊的欄。 */
    private static final double GUTTER_WIDTH = 0.05;

    /**
     * 一欄的左右範圍。
     *
     * @param x0 左緣比例
     * @param x1 右緣比例
     */
    public record Column(double x0, double x1) {
    }

    public ColumnLayout {
        columns = columns == null ? List.of() : List.copyOf(columns);
    }

    /**
     * 區塊屬於第幾欄。
     *
     * @return 1 起算的欄號；跨欄（太寬或橫跨欄間空白）回傳 0；沒有 bbox 回傳 -1（由呼叫端沿用前一個區塊的欄）
     */
    public int columnOf(BBox bbox) {
        if (bbox == null) {
            return -1;
        }
        if (bbox.x1() - bbox.x0() > SPANNING_WIDTH) {
            return 0;
        }
        int best = 0;
        double bestOverlap = 0;
        for (int i = 0; i < columns.size(); i++) {
            Column c = columns.get(i);
            double overlap = Math.min(bbox.x1(), c.x1()) - Math.max(bbox.x0(), c.x0());
            if (overlap > bestOverlap) {
                bestOverlap = overlap;
                best = i + 1;
            }
        }
        // 大部分落在某一欄才算；橫跨兩欄的置中標題算跨欄
        double width = Math.max(bbox.x1() - bbox.x0(), 1e-6);
        if (bestOverlap / width >= 0.8) {
            return best;
        }
        return width < GUTTER_WIDTH && bestOverlap <= 0 ? -1 : 0;
    }

    /**
     * 依區塊 bbox 偵測分欄。判準是「左右並排且垂直重疊」：同一高度有兩塊以上內容並排才是多欄，
     * 單欄頁的縮排段落或靠右短句不會被當成分欄。
     *
     * @param page            頁面
     * @param minColumnHeight 每欄內容總高度至少佔頁高的比例（0..1），太少的視為零星內容
     * @return 多欄時回傳版面；單欄、沒有 bbox 時回傳 null
     */
    public static ColumnLayout detect(Page page, double minColumnHeight) {
        /** 參與判斷的區塊：非頁首頁尾、有 bbox、不是全寬。 */
        List<BBox> boxes = new ArrayList<>();
        for (Block b : page.blocks()) {
            if (!b.furniture() && b.bbox() != null && b.bbox().x1() - b.bbox().x0() <= SPANNING_WIDTH) {
                boxes.add(b.bbox());
            }
        }
        boxes.sort(Comparator.comparingDouble(BBox::x0));
        // x 範圍重疊的區塊合併成同一欄
        List<double[]> spans = new ArrayList<>();
        List<List<BBox>> members = new ArrayList<>();
        for (BBox box : boxes) {
            double[] last = spans.isEmpty() ? null : spans.getLast();
            if (last != null && box.x0() < last[1] - X_TOLERANCE) {
                last[1] = Math.max(last[1], box.x1());
                members.getLast().add(box);
            } else {
                spans.add(new double[] {box.x0(), box.x1()});
                members.add(new ArrayList<>(List.of(box)));
            }
        }
        List<Column> columns = new ArrayList<>();
        List<List<BBox>> kept = new ArrayList<>();
        for (int i = 0; i < spans.size(); i++) {
            double height = members.get(i).stream().mapToDouble(b -> b.y1() - b.y0()).sum();
            if (height >= minColumnHeight) {
                columns.add(new Column(spans.get(i)[0], spans.get(i)[1]));
                kept.add(members.get(i));
            }
        }
        if (columns.size() < 2 || !sideBySide(kept)) {
            return null;
        }
        return new ColumnLayout(columns);
    }

    /**
     * 為整份文件每頁偵測分欄並寫入 {@link Page#layout()}。須在所有重建 Page 的步驟之後執行。
     *
     * @param minColumnHeight 見 {@link #detect(Page, double)}
     */
    public static UnifiedDoc annotate(UnifiedDoc doc, double minColumnHeight) {
        List<Page> pages = doc.pages().stream().map(p -> p.withLayout(detect(p, minColumnHeight))).toList();
        return new UnifiedDoc(doc.schemaVersion(), doc.sourceName(), doc.sourceSha256(), doc.engine(),
                doc.parsedAt(), pages, doc.issues());
    }

    /** 相鄰兩欄是否有垂直重疊的區塊（真的並排，而不是上下排列）。 */
    private static boolean sideBySide(List<List<BBox>> columns) {
        for (int i = 0; i + 1 < columns.size(); i++) {
            boolean found = false;
            for (BBox a : columns.get(i)) {
                for (BBox b : columns.get(i + 1)) {
                    if (Math.min(a.y1(), b.y1()) - Math.max(a.y0(), b.y0()) > 0) {
                        found = true;
                    }
                }
            }
            if (!found) {
                return false;
            }
        }
        return true;
    }
}
