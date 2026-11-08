package io.docrefinery.pipeline.table.summary;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.storage.table.TableFactStore.SummaryFact;
import io.docrefinery.storage.table.TableFactStore.SummaryTable;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * 表格摘要：以原表欄（col_no）為單位；同標籤的欄不合併；最高最低只在同一列分組內比較、排除總計列；無效格不參與。
 * 資料形狀取自「表1-2 勞動力參與率」（合併表頭被拆錯：兩欄都叫「103年」）。
 */
class TableSummaryBuilderTest {

    private static SummaryFact f(int row, int col, List<String> rowLabels, String colLabel, String period, String value,
            boolean total, boolean valid) {
        return new SummaryFact(row, col, rowLabels, List.of(colLabel), period,
                value == null ? null : new BigDecimal(value), "%", total, valid);
    }

    private static List<SummaryFact> facts() {
        List<SummaryFact> out = new ArrayList<>();
        // 欄 1「103年」（男）、欄 4「103年」（女）：同標籤不同欄
        String[][] rows = {
                {"2", "", "總 計", "66.78", "50.64"},
                {"4", "年齡", "15~24歲", "29.04", "29.70"},
                {"5", "年齡", "25~44歲", "94.61", "79.37"},
                {"6", "年齡", "65歲以上", "12.30", "4.10"},
                {"10", "教育程度", "大專及以上", "70.00", "65.00"},
                {"11", "教育程度", "國中及以下", "50.00", "99.99"}};
        for (String[] r : rows) {
            int row = Integer.parseInt(r[0]);
            List<String> labels = r[1].isEmpty() ? List.of(r[2]) : List.of(r[1], r[2]);
            boolean total = r[1].isEmpty();
            out.add(f(row, 1, labels, "103年", "2014", r[3], total, true));
            // 國中及以下的女性格無效（例如 OCR 錯誤）：不參與計算
            out.add(f(row, 4, labels, "103年", "2014", r[4], total, row != 11));
        }
        return out;
    }

    @Test
    @SuppressWarnings("unchecked")
    void buildsPerColumnTotalsAndGroupedExtremes() {
        Map<String, Object> s = TableSummaryBuilder.build(
                new SummaryTable(UUID.randomUUID(), UUID.randomUUID(), "表1-2 勞動力參與率", null, "%"), facts());

        assertThat(s.get("version")).isEqualTo(TableSummaryBuilder.VERSION);
        assertThat(s.get("rowGroups")).isEqualTo(List.of("年齡", "教育程度"));
        assertThat(s.get("periods")).isEqualTo(List.of("2014"));
        assertThat(s.get("invalidFacts")).isEqualTo(1);
        List<Map<String, Object>> cols = (List<Map<String, Object>>) s.get("columns");
        assertThat(cols).extracting(c -> c.get("col")).containsExactly(1, 4);
        assertThat(cols).extracting(c -> c.get("label")).containsExactly("103年", "103年");

        Map<String, Object> male = cols.get(0);
        assertThat((Map<String, Object>) male.get("total")).containsEntry("row", 2).containsEntry("label", "總 計")
                .containsEntry("value", new BigDecimal("66.78"));
        List<Map<String, Object>> groups = (List<Map<String, Object>>) male.get("groups");
        assertThat(groups).extracting(g -> g.get("group")).containsExactly("年齡", "教育程度");
        Map<String, Object> age = groups.get(0);
        assertThat((Map<String, Object>) age.get("max")).containsEntry("label", "25~44歲")
                .containsEntry("value", new BigDecimal("94.61"));
        assertThat((Map<String, Object>) age.get("min")).containsEntry("label", "65歲以上");
        assertThat(age.get("count")).isEqualTo(3);
        assertThat(male).containsEntry("period", "2014");

        // 女性欄：無效格（國中及以下 99.99）不參與，教育程度只剩一格
        Map<String, Object> femaleEdu = ((List<Map<String, Object>>) cols.get(1).get("groups")).get(1);
        assertThat((Map<String, Object>) femaleEdu.get("max")).containsEntry("value", new BigDecimal("65.00"));
        assertThat(femaleEdu.get("count")).isEqualTo(1);

        // 每列跨欄：25~44歲 男 94.61 > 女 79.37；國中及以下只有一欄有效 → 不比較
        List<Map<String, Object>> rowViews = (List<Map<String, Object>>) s.get("rowsAcrossColumns");
        Map<String, Object> r25 = rowViews.stream().filter(v -> v.get("row").equals(5)).findFirst().orElseThrow();
        assertThat(r25.get("label")).isEqualTo("年齡 > 25~44歲");
        assertThat((Map<String, Object>) r25.get("max")).containsEntry("col", 1);
        assertThat((Map<String, Object>) r25.get("min")).containsEntry("col", 4);
        assertThat(rowViews).noneMatch(v -> v.get("row").equals(11));
        assertThat(rowViews.get(0)).containsEntry("total", true);
    }

    @Test
    @SuppressWarnings("unchecked")
    void capsColumns() {
        List<SummaryFact> many = new ArrayList<>();
        for (int c = 1; c <= 35; c++) {
            many.add(f(1, c, List.of("總計"), "欄" + c, null, "1", true, true));
        }
        Map<String, Object> s = TableSummaryBuilder.build(
                new SummaryTable(UUID.randomUUID(), UUID.randomUUID(), "大表", null, null), many);

        assertThat((List<Object>) s.get("columns")).hasSize(TableSummaryBuilder.MAX_COLUMNS);
        assertThat(s.get("truncatedColumns")).isEqualTo(5);
    }

    /** 時間序列表（列是年份）：整欄期間不一致時不寫欄期間。 */
    @Test
    @SuppressWarnings("unchecked")
    void columnPeriodOnlyWhenUniform() {
        List<SummaryFact> ts = List.of(f(1, 1, List.of("69年"), "勞動力", "1980", "6488", false, true),
                f(2, 1, List.of("114年"), "勞動力", "2025", "12039", false, true));
        Map<String, Object> s = TableSummaryBuilder.build(
                new SummaryTable(UUID.randomUUID(), UUID.randomUUID(), "歷年", null, "千人"), ts);

        Map<String, Object> col = ((List<Map<String, Object>>) s.get("columns")).get(0);
        assertThat(col).doesNotContainKey("period");
        assertThat(s.get("periods")).isEqualTo(List.of("1980", "2025"));
    }

    /** 增減列不和水準值比較；增減欄標記 change；顯示標籤去掉「單位：…」。 */
    @Test
    @SuppressWarnings("unchecked")
    void changeRowsAndColumnsStaySeparate() {
        List<SummaryFact> fs = new ArrayList<>();
        String[][] rows = {{"1", "109年", "100"}, {"2", "113年", "120"}, {"3", "較112年增減%", "-1.23"}};
        for (String[] r : rows) {
            fs.add(f(Integer.parseInt(r[0]), 1, List.of("件數", r[1]), "單位：萬件 男性", null, r[2], false, true));
            fs.add(f(Integer.parseInt(r[0]), 2, List.of("件數", r[1]), "增減數 (百分點)", null, "0.5", false, true));
        }
        Map<String, Object> s = TableSummaryBuilder.build(
                new SummaryTable(UUID.randomUUID(), UUID.randomUUID(), "表9-8", null, null), fs);

        List<Map<String, Object>> cols = (List<Map<String, Object>>) s.get("columns");
        assertThat(cols.get(0).get("label")).isEqualTo("男性");
        Map<String, Object> g = ((List<Map<String, Object>>) cols.get(0).get("groups")).get(0);
        assertThat((Map<String, Object>) g.get("min")).containsEntry("label", "109年");
        assertThat(g.get("count")).isEqualTo(2);
        assertThat(cols.get(1)).containsEntry("change", true);
        // 跨欄比較：水準值列只看水準值欄（增減欄排除，只剩一欄 → 不比較）
        List<Map<String, Object>> rv = (List<Map<String, Object>>) s.get("rowsAcrossColumns");
        assertThat(rv).extracting(v -> v.get("row")).containsExactly(3);
    }

    /**
     * 同一欄混有不同性質的列（家庭收支表）：樣本數、標準差不和金額比大小；比率列另成一組（單位 %）；
     * 增減% 列標成增減且單位 %。
     */
    @Test
    @SuppressWarnings("unchecked")
    void separatesAuxiliaryPercentAndChangeRows() {
        List<SummaryFact> in = new ArrayList<>();
        String[][] rows = {
                {"1", "樣本戶數", "3000", "2800"},
                {"2", "平均每戶可支配所得", "1200000", "1350000"},
                {"3", "可支配所得標準差", "800000", "820000"},
                {"4", "儲蓄率(%)", "20.5", "22.1"},
                {"5", "所得收入者占比率", "60.1", "61.3"},
                {"6", "較109年增減%", "5.27", "-38.38"}};
        for (String[] r : rows) {
            int row = Integer.parseInt(r[0]);
            in.add(new SummaryFact(row, 1, List.of(r[1]), List.of("111年"), null, new BigDecimal(r[2]), "元", false, true));
            in.add(new SummaryFact(row, 2, List.of(r[1]), List.of("112年"), null, new BigDecimal(r[3]), "元", false, true));
        }

        Map<String, Object> s = TableSummaryBuilder.build(
                new SummaryTable(UUID.randomUUID(), UUID.randomUUID(), "家庭收支", null, "元"), in);

        List<Map<String, Object>> groups = (List<Map<String, Object>>) ((List<Map<String, Object>>) s.get("columns"))
                .get(0).get("groups");
        // 水準值只剩可支配所得一列；比率兩列另成一組
        Map<String, Object> level = groups.stream().filter(g -> !g.containsKey("kind")).findFirst().orElseThrow();
        assertThat(level.get("count")).isEqualTo(1);
        assertThat((Map<String, Object>) level.get("max")).containsEntry("label", "平均每戶可支配所得");
        Map<String, Object> pct = groups.stream().filter(g -> "percent".equals(g.get("kind"))).findFirst()
                .orElseThrow();
        assertThat(pct).containsEntry("unit", "%").containsEntry("count", 2);
        assertThat(groups).noneMatch(g -> "aux".equals(g.get("kind")) || "change".equals(g.get("kind")));

        List<Map<String, Object>> views = (List<Map<String, Object>>) s.get("rowsAcrossColumns");
        Map<String, Object> sample = views.stream().filter(v -> v.get("row").equals(1)).findFirst().orElseThrow();
        assertThat(sample).containsEntry("auxiliary", true).doesNotContainKey("unit");
        Map<String, Object> change = views.stream().filter(v -> v.get("row").equals(6)).findFirst().orElseThrow();
        assertThat(change).containsEntry("change", true).containsEntry("unit", "%");
        Map<String, Object> saving = views.stream().filter(v -> v.get("row").equals(4)).findFirst().orElseThrow();
        assertThat(saving).containsEntry("unit", "%");
    }

    /** 「失聯率」「勞參率」等以「率」結尾的列是比率（增加率、成長率仍算增減）。 */
    @Test
    void rateSuffixIsPercent() {
        assertThat(TableSummaryBuilder.kind(List.of("失聯率"))).isEqualTo("percent");
        assertThat(TableSummaryBuilder.kind(List.of("女性", "勞動力參與率"))).isEqualTo("percent");
        assertThat(TableSummaryBuilder.kind(List.of("成長率"))).isEqualTo("change");
        assertThat(TableSummaryBuilder.kind(List.of("失聯人數"))).isEqualTo("level");
    }
}
