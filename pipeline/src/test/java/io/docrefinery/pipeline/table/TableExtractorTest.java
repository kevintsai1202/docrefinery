package io.docrefinery.pipeline.table;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.core.doc.UnifiedDoc;
import io.docrefinery.core.doc.UnifiedDocJson;
import io.docrefinery.core.profile.TableRules;
import io.docrefinery.core.profile.TableType;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * 以主計總處《114 年人力運用調查報告》12 頁表格的實際解析結果（fixture：gov-tables.json）驗證表格入庫：
 * 表名、單位、期間、分類、合併列拆分、驗證問題標記。只用規則（不呼叫 Jev）。
 */
class TableExtractorTest {

    /** 與內建預設（api 的 table-rules/gov-statistics.json）相同的規則。 */
    static final TableRules RULES = new TableRules(
            List.of("單\\s*位\\s*[：:]\\s*([^\\s|]+(?:\\s*[；;]\\s*[^\\s|]+)?)", "Unit\\s*[：:]\\s*([^\\s|]+)"),
            List.of("%", "千人", "人", "月", "小時", "元", "千元", "百萬元", "億元", "戶", "家"),
            List.of("^(?:附\\s*)?表\\s*[0-9０-９]+", "^TABLE\\s+\\d+"),
            List.of(new TableType("time-series", "歷年時間序列表", "列為年度",
                            "^\\s*(?:民國)?\\s*\\d{2,3}\\s*年|^(?:19|20)\\d{2}\\b", List.of(), null),
                    new TableType("indicator-trend", "指標趨勢表", "欄為年度", null, List.of(),
                            "\\d{2,3}\\s*年|^(?:19|20)\\d{2}$"),
                    new TableType("cross-tab", "特性別交叉表", "列為特性分組", null,
                            List.of("總計", "合計", "男", "女", "歲", "國中", "高中", "高職", "大專", "大學", "研究所",
                                    "未婚", "有配偶", "喪偶", "業", "人員"), null)),
            List.of("---"));

    static List<TableExtractor.ExtractedTable> tables;

    @BeforeAll
    static void extract() throws Exception {
        UnifiedDoc doc;
        try (InputStream in = TableExtractorTest.class.getResourceAsStream("/table/gov-tables.json")) {
            doc = UnifiedDocJson.read(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
        tables = new TableExtractor(new TableClassifier(null)).extract(doc, RULES, 0.5, 0.6, "test");
    }

    /** 表1：欄為年度的指標表 → indicator-trend；期間由欄標籤轉西元；列標籤的單位優先。 */
    @Test
    void indicatorTrendTable() {
        TableExtractor.ExtractedTable t = table(1, 0);
        assertThat(t.title()).startsWith("表1");
        assertThat(t.classification().typeId()).isEqualTo("indicator-trend");
        NormalizedFact first = t.table().facts().getFirst();
        assertThat(first.rowLabels()).containsExactly("總就業人數(千人)");
        assertThat(first.period()).isEqualTo("2020");
        assertThat(first.unit()).isEqualTo("千人");
        assertThat(first.value()).isEqualByComparingTo("11462");
        // 分組列「性別」成為上層標籤；比率列單位為 %
        assertThat(t.table().facts()).anySatisfy(f -> {
            assertThat(f.rowLabels()).containsExactly("性別", "男性 (千人)");
            assertThat(f.unit()).isEqualTo("千人");
        });
    }

    /** 表１歷年勞動力參與率：列為年度 → time-series；單位取自「單位：％」；西元年欄是標籤不是數值。 */
    @Test
    void timeSeriesTableUsesYearLabels() {
        TableExtractor.ExtractedTable t = tables.stream().filter(x -> x.title() != null && x.title().contains("勞動力參與率"))
                .findFirst().orElseThrow();
        assertThat(t.classification().typeId()).isEqualTo("time-series");
        assertThat(t.table().unit()).isEqualTo("%");
        assertThat(t.table().labelCols()).isEqualTo(2);
        assertThat(t.table().facts()).anySatisfy(f -> {
            assertThat(f.period()).isEqualTo("1980");
            assertThat(f.value()).isEqualByComparingTo("57.87");
        });
    }

    /** 合併列「１１３年 １１４年 | 11 580 11 635」拆成兩年各一筆。 */
    @Test
    void mergedRowsAreSplit() {
        TableExtractor.ExtractedTable t = tables.stream().filter(x -> x.title() != null && x.title().contains("現職工作期間"))
                .findFirst().orElseThrow();
        assertThat(t.table().facts()).anySatisfy(f -> {
            assertThat(f.period()).isEqualTo("2025");
            assertThat(f.value()).isEqualByComparingTo("11635");
            assertThat(f.issue()).isEqualTo("由合併列拆出");
        });
        assertThat(t.table().facts()).anySatisfy(f -> {
            assertThat(f.period()).isEqualTo("2024");
            assertThat(f.value()).isEqualByComparingTo("11580");
        });
    }

    /** 跨頁對開表的右半頁（第 7 頁）：從第 6 頁補上年度列標籤，合併列也能拆開。 */
    @Test
    void rightHalfInheritsRowLabelsFromLeftPage() {
        TableExtractor.ExtractedTable right = tables.stream().filter(t -> t.pageNo() == 7).findFirst().orElseThrow();
        assertThat(right.table().labelCols()).isEqualTo(2);
        assertThat(right.title()).startsWith("表４").endsWith("（右半頁）");
        assertThat(right.table().issues()).anySatisfy(i -> assertThat(i).contains("列標籤取自第 6 頁"));
        // 右頁第一列 679（想換工作小計）是 1980 年，最後一列 239 是 2025 年（左頁合計 948 = 679 + 269 驗證對齊）
        assertThat(right.table().facts()).anySatisfy(f -> {
            assertThat(f.raw()).isEqualTo("679");
            assertThat(f.period()).isEqualTo("1980");
        });
        assertThat(right.table().facts()).anySatisfy(f -> {
            assertThat(f.raw()).isEqualTo("239");
            assertThat(f.period()).isEqualTo("2025");
        });
        assertThat(right.table().facts()).anySatisfy(f -> {
            assertThat(f.period()).isEqualTo("2024");
            assertThat(f.issue()).isEqualTo("由合併列拆出");
        });
    }

    @Test
    void distinctYearsHandlesMixedCalendars() {
        assertThat(TableNumbers.yearCount("2023 １１３年")).isEqualTo(2);
        assertThat(TableNumbers.yearCount("６９年 1980")).isEqualTo(1);
        assertThat(TableNumbers.yearCount("８９年 ９０年 2000 2001")).isEqualTo(2);
    }

    /** 整體：每個表格都有事實；大多數格通過驗證。 */
    @Test
    void overallParseRate() {
        long facts = tables.stream().mapToLong(t -> t.table().facts().size()).sum();
        long valid = tables.stream().flatMap(t -> t.table().facts().stream()).filter(NormalizedFact::valid).count();
        StringBuilder report = new StringBuilder();
        tables.forEach(t -> {
            report.append("p%d %s type=%s unit=%s hdr=%d lbl=%d facts=%d %s%n".formatted(t.pageNo(), t.title(),
                    t.classification().typeId(), t.table().unit(), t.table().headerRows(), t.table().labelCols(),
                    t.table().facts().size(), t.table().issues()));
            t.table().facts().stream().filter(f -> !f.valid()).limit(8).forEach(f -> report.append(
                    "   r%d c%d %s | %s | raw=%s | %s%n".formatted(f.row(), f.col(), f.rowLabels(), f.colLabels(),
                            f.raw(), f.issue())));
        });
        try {
            java.nio.file.Files.writeString(java.nio.file.Path.of("target/table-report.txt"), report.toString());
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
        tables.forEach(t -> System.out.printf("p%d %s type=%s(%s %.2f) unit=%s hdr=%d lbl=%d facts=%d review=%s %s%n",
                t.pageNo(), t.title(), t.classification().typeId(), t.classification().source(),
                t.classification().confidence(), t.table().unit(), t.table().headerRows(), t.table().labelCols(),
                t.table().facts().size(), t.needsReview(), t.table().issues()));
        System.out.printf("facts=%d valid=%d%n", facts, valid);
        assertThat(facts).isGreaterThan(1000);
        assertThat((double) valid / facts).isGreaterThan(0.9);
    }

    @Test
    void numbers() {
        assertThat(TableNumbers.parse("11 462")).isEqualByComparingTo("11462");
        assertThat(TableNumbers.parse("-2.42")).isEqualByComparingTo("-2.42");
        assertThat(TableNumbers.parse("( 0.06)")).isEqualByComparingTo("0.06");
        assertThat(TableNumbers.parse("5.21 5.77")).isNull();
        assertThat(TableNumbers.split("11 580 11 635", 2)).containsExactly(new BigDecimal("11580"), new BigDecimal("11635"));
        assertThat(TableNumbers.split("888 844", 2)).containsExactly(new BigDecimal("888"), new BigDecimal("844"));
        assertThat(TableNumbers.period("６９年")).isEqualTo("1980");
        assertThat(TableNumbers.period("114年 10月")).isEqualTo("2025-10");
        assertThat(TableNumbers.isMissing("-")).isTrue();
    }

    /** 標籤清理：中文字之間因換行產生的空白去掉；英文與數字之間的空白保留。 */
    @Test
    void labelCleanupJoinsBrokenChineseWords() {
        assertThat(TableNormalizer.cleanLabel("運輸及 倉儲業")).isEqualTo("運輸及倉儲業");
        assertThat(TableNormalizer.cleanLabel("求學及準 備升學")).isEqualTo("求學及準備升學");
        assertThat(TableNormalizer.cleanLabel("Not expected  to seek")).isEqualTo("Not expected to seek");
        assertThat(TableNormalizer.cleanLabel("113年 5月")).isEqualTo("113年 5月");
        // 逐字拆開的數字（「2 0 2 3」）接回；一般的數字間空白（「113年 5月」「1 2」）不動
        assertThat(TableNormalizer.cleanLabel("2 0 2 3 經濟戶長性別")).isEqualTo("2023 經濟戶長性別");
        assertThat(TableNormalizer.cleanLabel("第 1 2 組")).isEqualTo("第 1 2 組");
    }

    /** 量級異常：同欄數值差 100 倍以上（多格被合併成一個數，例如 5 540 948）標記無效，不進查詢。 */
    @Test
    void mergedCellsWithHugeValuesAreInvalid() {
        tables.forEach(t -> t.table().facts().stream()
                .filter(f -> f.valid() && f.value() != null && f.raw().matches("\\d{1,3}( \\d{3}){2,}"))
                .forEach(f -> assertThat(f.value()).as("p%d %s %s", t.pageNo(), t.title(), f.raw())
                        .isLessThan(new BigDecimal("1000000"))));
        assertThat(tables.stream().flatMap(t -> t.table().facts().stream())
                .anyMatch(f -> !f.valid() && f.issue() != null
                        && (f.issue().startsWith("數值量級") || f.issue().startsWith("超過合理量級")))).isTrue();
    }

    /** 第 pageNo 頁的第 index 個表格。 */
    private static TableExtractor.ExtractedTable table(int pageNo, int index) {
        return tables.stream().filter(t -> t.pageNo() == pageNo).skip(index).findFirst().orElseThrow();
    }

    /** 目錄頁（章節名 + 點線 + 頁碼）被引擎當成表格：不入庫。一般表格不受影響。 */
    @Test
    void tableOfContentsIsNotATable() {
        String[][] toc = {
                {"貳、調查概況 ..........................", "........ (01)"},
                {"參、統計結果提要分析 ..................", "(04)"},
                {"一、勞工整體工作滿意度 ................", "(04)"},
                {"二、勞工延長工時 ……………………", "(08)"}};
        String[][] data = {
                {"項目", "112年", "113年"},
                {"總計", "100", "120"},
                {"男", "60", "70"}};
        assertThat(TableExtractor.isTableOfContents(toc)).isTrue();
        assertThat(TableExtractor.isTableOfContents(data)).isFalse();
    }

    /** 圖表轉數據：圖片交給 charts 轉成表格入庫；標籤沒有期間時取圖表標題的期間（113年10月 → 2024-10）。 */
    @Test
    void chartBecomesTableWithPeriodFromTitle() {
        io.docrefinery.core.doc.ImageBlock img = new io.docrefinery.core.doc.ImageBlock("#/pictures/0", 1,
                new io.docrefinery.core.doc.BBox(0.1, 0.1, 0.9, 0.5), false, "image/png", null, "key",
                "113年10月（長條圖）", java.util.List.of(), "bar_chart", 0.9);
        java.util.List<io.docrefinery.core.doc.TableCell> cells = new java.util.ArrayList<>();
        String[][] grid = {{"項目", "有提出", "沒有提出"}, {"全體", "26.9", "73.1"}, {"男", "29.9", "70.1"}};
        for (int r = 0; r < grid.length; r++) {
            for (int c = 0; c < 3; c++) {
                cells.add(new io.docrefinery.core.doc.TableCell(r, c, 1, 1, grid[r][c], r == 0, c == 0 && r > 0));
            }
        }
        io.docrefinery.core.doc.TableBlock chart = new io.docrefinery.core.doc.TableBlock("#/pictures/0", 1,
                img.bbox(), false, 3, 3, cells, "113年10月（單位：%）", null);
        UnifiedDoc doc = new UnifiedDoc(UnifiedDoc.CURRENT_SCHEMA_VERSION, "c.pdf", "sha", null, null,
                java.util.List.of(new io.docrefinery.core.doc.Page(1, null, null, java.util.List.of(img))),
                java.util.List.of());

        java.util.List<TableExtractor.ExtractedTable> out = new TableExtractor(new TableClassifier(null)).extract(doc,
                RULES, 0.5, 0.6, "t", null, i -> java.util.List.of(new ChartTableExtractor.Chart(chart, false, null)));

        assertThat(out).hasSize(1);
        assertThat(out.getFirst().blockId()).isEqualTo("#/pictures/0");
        assertThat(out.getFirst().table().facts()).isNotEmpty()
                .allSatisfy(f -> assertThat(f.period()).isEqualTo("2024-10"));
        assertThat(out.getFirst().table().unit()).isEqualTo("%");
    }
}
