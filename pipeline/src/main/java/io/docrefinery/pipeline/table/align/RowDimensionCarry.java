package io.docrefinery.pipeline.table.align;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 合併維度的列（表格為了美觀只寫一次維度值）：
 * <pre>
 * 性別
 *   男性 (千人)        438   ← 這一列有維度值：性別＝男
 *   年增率(%)          1.10  ← 沒有維度值，但屬於男性
 *   占其就業人數比率(%) 6.89  ← 同上
 *   女性 (千人)        361   ← 換成性別＝女
 * </pre>
 * 同一分組（列標籤路徑第一層）內，沒有維度值的列沿用上一個有維度值的列；分組改變或遇到彙總列就停止。
 * 一列一列依序呼叫 {@link #next}。
 */
public final class RowDimensionCarry {

    /** 目前沿用中的維度與所屬分組。 */
    private Map<String, String> last = Map.of();
    private String lastGroup;

    /**
     * 處理下一列。
     *
     * @param rowLabels 列標籤路徑
     * @param rowDims   這一列自己的維度（只看列標籤）
     * @param total     是否彙總列
     * @return 應補上的維度（沒有則為空）
     */
    public Map<String, String> next(List<String> rowLabels, Map<String, String> rowDims, boolean total) {
        String group = rowLabels.size() > 1 ? rowLabels.getFirst() : null;
        if (!Objects.equals(group, lastGroup)) {
            last = Map.of();
            lastGroup = group;
        }
        if (total) {
            last = Map.of();
            return Map.of();
        }
        if (!rowDims.isEmpty()) {
            last = new LinkedHashMap<>(rowDims);
            last.remove("inherited");
            last.remove("carried");
            last.keySet().removeIf(k -> k.endsWith("_published"));
            return Map.of();
        }
        return group == null ? Map.of() : last;
    }
}
