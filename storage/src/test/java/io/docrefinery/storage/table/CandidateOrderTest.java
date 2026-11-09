package io.docrefinery.storage.table;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 對不到的標籤批次 upsert 前依標籤排序：同專案兩份文件同時對齊時，若各自以不同順序鎖同一批列會死結
 * （2026-11-09 線上：PessimisticLockingFailureException on INSERT INTO alignment_candidate）。
 */
class CandidateOrderTest {

    private static CandidateRow row(String label) {
        return new CandidateRow(label, List.of(), null, 1, null, null, null);
    }

    @Test
    void 依截斷後的標籤排序() {
        List<CandidateRow> sorted = TableFactStore.lockOrder(List.of(row("乙"), row("甲"), row("丙")));
        assertThat(sorted).extracting(CandidateRow::normalizedLabel).containsExactly("丙", "乙", "甲");
        // 兩個交易拿到同一批（順序不同）時排序結果一致
        assertThat(TableFactStore.lockOrder(List.of(row("甲"), row("丙"), row("乙"))))
                .extracting(CandidateRow::normalizedLabel).containsExactlyElementsOf(
                        sorted.stream().map(CandidateRow::normalizedLabel).toList());
    }
}
