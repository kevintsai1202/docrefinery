package io.docrefinery.storage.document;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 樣本的純字串邏輯：標題挑選與截斷（不相依資料庫）。 */
class DocumentTimelineSamplesTest {

    @Test
    void titleUsesLastHeadingOtherwiseContentPrefix() {
        assertThat(DocumentTimelineStore.title("第三章 調查結果", "內文")).isEqualTo("第三章 調查結果");
        assertThat(DocumentTimelineStore.title(null, "第一行\n第二行內容很長很長很長很長很長很長很長很長"))
                .isEqualTo("第一行 第二行內容" + "很長".repeat(7) + "很…");
        assertThat(DocumentTimelineStore.title("  ", "短內容")).isEqualTo("短內容");
        assertThat(DocumentTimelineStore.title(null, null)).isEmpty();
    }

    @Test
    void clipTruncatesOnlyWhenTooLong() {
        assertThat(DocumentTimelineStore.clip("12345", 5)).isEqualTo("12345");
        assertThat(DocumentTimelineStore.clip("123456", 5)).isEqualTo("12345…");
        assertThat(DocumentTimelineStore.clip(null, 5)).isEmpty();
        // 代理對（表情符號）不被切半
        assertThat(DocumentTimelineStore.clip("😀😀😀", 2)).isEqualTo("😀😀…");
    }

    @Test
    void tableTitleFallsBackToOrdinal() {
        assertThat(DocumentTimelineStore.tableTitle("表1 人口", 0)).isEqualTo("表1 人口");
        assertThat(DocumentTimelineStore.tableTitle(null, 4)).isEqualTo("表 5");
        assertThat(DocumentTimelineStore.tableTitle(" ", 0)).isEqualTo("表 1");
    }
}
