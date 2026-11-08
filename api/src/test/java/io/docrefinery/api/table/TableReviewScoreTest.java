package io.docrefinery.api.table;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.storage.table.TableDetail;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * 待審表格的品質分數（越高越需要先處理）：無效格比例、缺列名、LLM 重建未通過、表格重點的「注意」、其他問題數。
 */
class TableReviewScoreTest {

    private static TableDetail table(int facts, int invalid, int labelCols, List<String> issues) {
        return new TableDetail(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "a.pdf", 0,
                1, "#/tables/0", "表1", "%", "cross-tab", "RULE", 0.9, null, null, null, 1, labelCols, facts, invalid,
                issues, List.of(), true);
    }

    @Test
    void worseTablesScoreHigherWithReasons() {
        TableReviewScore.Scored bad = TableReviewScore.score(table(100, 50, 0,
                List.of("LLM 重建（讀文字）未通過驗證（…），沿用原表", "驗證未過的儲存格 50 個")), true);
        TableReviewScore.Scored mild = TableReviewScore.score(table(100, 2, 1, List.of("驗證未過的儲存格 2 個")), false);

        assertThat(bad.score()).isGreaterThan(mild.score());
        assertThat(bad.reasons()).contains("無效格 50%", "缺列名", "LLM 重建未通過", "表格重點提醒可能抽取有誤");
        assertThat(mild.reasons()).containsExactly("無效格 2%");
    }

    @Test
    void scoreIsBoundedAndCleanTableIsZero() {
        assertThat(TableReviewScore.score(table(10, 0, 1, List.of()), false).score()).isZero();
        assertThat(TableReviewScore.score(table(10, 10, 0,
                List.of("LLM 重建失敗", "a", "b", "c", "d")), true).score()).isLessThanOrEqualTo(100);
        // 沒有事實（全是文字）的表不因除以零出錯
        assertThat(TableReviewScore.score(table(0, 0, 1, List.of()), false).score()).isZero();
    }
}
