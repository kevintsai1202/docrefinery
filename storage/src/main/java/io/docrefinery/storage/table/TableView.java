package io.docrefinery.storage.table;

import java.util.List;
import java.util.UUID;

/**
 * 查詢用的表格摘要（API 回傳）。
 */
public record TableView(UUID id, int ordinal, int pageNo, String blockId, String title, String unit,
                        String tableType, String typeSource, double typeConfidence, int factCount, int invalidCount,
                        List<String> issues, boolean needsReview) {
}
