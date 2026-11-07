package io.docrefinery.pipeline.table.align;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.core.profile.TableRules;
import io.docrefinery.storage.schema.CategoryRow;
import io.docrefinery.storage.schema.DimensionRow;
import io.docrefinery.storage.schema.DimensionValueRow;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 維度對齊與表格種類：實際報告的標籤寫法（拆開的中文、括號單位、中英對照、年齡區間各種寫法、改制前縣市）。
 */
class TableAlignerTest {

    static final List<DimensionRow> DIMS = List.of(
            new DimensionRow("region", "縣市", null, false, "TEMPLATE", List.of(
                    v("臺北市", "台北市", "北市"), v("新北市"),
                    new DimensionValueRow("臺北縣", List.of("台北縣"), null, null, LocalDate.of(2010, 12, 24), "新北市",
                            "BUILTIN"))),
            new DimensionRow("sex", "性別", null, false, "TEMPLATE", List.of(v("男", "男性", "Male"), v("女", "女性"))),
            new DimensionRow("age_group", "年齡組", null, false, "TEMPLATE", List.of(v("15~24歲"), v("65歲以上"))),
            new DimensionRow("education", "教育程度", null, false, "TEMPLATE", List.of(v("高級中等", "高中職"))));

    static final TableRules RULES = new TableRules(List.of(), List.of("%", "千人", "人"), List.of(), List.of(), List.of(),
            List.of("總計", "合計", "平均", "Total"),
            Map.of("千人", new TableRules.UnitConversion("人", new BigDecimal("1000"))));

    @Test
    void labelKeyNormalizesRealLabels() {
        assertThat(LabelKey.of("性 別")).isEqualTo("性別");
        assertThat(LabelKey.of("男性 (千人)")).isEqualTo("男性");
        assertThat(LabelKey.of("臺北市 Taipei City")).isEqualTo("臺北市");
        assertThat(LabelKey.of("１５～２４歲")).isEqualTo("15~24歲");
        assertThat(LabelKey.of("15-24歲")).isEqualTo("15~24歲");
        assertThat(LabelKey.of("15歲至24歲")).isEqualTo("15~24歲");
        assertThat(LabelKey.of("65歲及以上")).isEqualTo("65歲以上");
        assertThat(LabelKey.of("高 級 中 等")).isEqualTo("高級中等");
    }

    @Test
    void alignsDimensionsTotalsAndUnits() {
        TableAligner a = new TableAligner(DIMS, RULES);

        TableAligner.FactResult r = a.align(fact(List.of("性 別", "男性 (千人)"), List.of("113年", "15-24歲"), "千人", "438"));
        assertThat(r.dimensions()).containsEntry("sex", "男").containsEntry("age_group", "15~24歲");
        assertThat(r.total()).isFalse();
        assertThat(r.stdValue()).isEqualByComparingTo("438000");
        assertThat(r.stdUnit()).isEqualTo("人");

        // 總計列：彙總，不是維度值
        assertThat(a.align(fact(List.of("總 計"), List.of("Total"), "%", "100")).total()).isTrue();

        // 改制前縣市：維度記改制後，原值另存
        assertThat(a.align(fact(List.of("台北縣"), List.of(), "人", "1")).dimensions())
                .containsEntry("region", "新北市").containsEntry("region_published", "臺北縣");
    }

    /** 表頭合併讓維度名稱黏在值前面：「性 女 Female」→ 性別＝女；指標名稱清掉英文與單位。 */
    @Test
    void dimensionNamePrefixAndCleanIndicator() {
        TableAligner a = new TableAligner(DIMS, RULES);
        TableAligner.FactResult r = a.align(fact(List.of("６９年"), List.of("性 女 Female", "Labor force （千人） 勞 動 力"),
                "千人", "1"));
        assertThat(r.dimensions()).containsEntry("sex", "女");
        assertThat(r.indicator()).isEqualTo("勞動力");
    }

    /** 「男性(千人)」下的「年增率」「占比」沿用性別＝男；換到「女性」改為女；換分組就停止。 */
    @Test
    void rowsCarryDimensionWithinGroup() {
        TableAligner a = new TableAligner(DIMS, RULES);
        RowDimensionCarry carry = new RowDimensionCarry();
        List<List<String>> rows = List.of(
                List.of("總就業人數(千人)"),
                List.of("性別", "男性 (千人)"), List.of("性別", "年增率(%)"), List.of("性別", "占其就業人數比率(%)"),
                List.of("性別", "女性 (千人)"), List.of("性別", "年增率(%)"),
                List.of("年齡別", "年增率(%)"));
        List<Map<String, String>> out = new java.util.ArrayList<>();
        for (List<String> r : rows) {
            out.add(carry.next(r, a.rowDimensions(r), false));
        }
        assertThat(out.get(0)).isEmpty();
        assertThat(out.get(2)).containsEntry("sex", "男");
        assertThat(out.get(3)).containsEntry("sex", "男");
        assertThat(out.get(5)).containsEntry("sex", "女");
        assertThat(out.get(6)).isEmpty();
    }

    /** 行政區帶出所屬縣市：「大里區」→ 行政區＝臺中市大里區、縣市＝臺中市。 */
    @Test
    void districtImpliesRegion() {
        List<DimensionRow> dims = new java.util.ArrayList<>(DIMS);
        dims.add(new DimensionRow("district", "行政區", null, false, "TEMPLATE", List.of(
                new DimensionValueRow("臺中市大里區", List.of("大里區"), "臺中市", null, null, null, "OPEN_DATA"))));
        TableAligner a = new TableAligner(dims, RULES);

        assertThat(a.align(fact(List.of("大里區"), List.of(), "人", "1")).dimensions())
                .containsEntry("district", "臺中市大里區").containsEntry("region", "臺中市");
    }

    @Test
    void unmatchedLabelsAreCollected() {
        TableAligner a = new TableAligner(DIMS, RULES);
        a.align(fact(List.of("年 齡", "15~19歲"), List.of("非典型工作者"), "千人", "1"));
        a.align(fact(List.of("年 齡", "15~19歲"), List.of("全時工作者"), "千人", "2"));

        assertThat(a.unmatched()).anySatisfy(u -> {
            assertThat(u.key()).isEqualTo("15~19歲");
            assertThat(u.occurrences()).isEqualTo(2);
            assertThat(u.groupLabel()).isEqualTo("年 齡");
        });
    }

    /** 種類：表名關鍵字優先；沒命中沿用同文件多數；列欄標籤不參與（避免全被歸到性別）。 */
    @Test
    void categorizeByTitleThenDocumentMajority() {
        List<CategoryRow> cats = List.of(
                new CategoryRow("youth", "青年就業", null, List.of("青年"), List.of(), "TEMPLATE"),
                new CategoryRow("gender", "性別勞動", null, List.of("性別", "男性"), List.of(), "TEMPLATE"));
        List<TableCategorizer.Result> r = new TableCategorizer(null).categorize(List.of(
                new TableCategorizer.Input("表1 青年勞工初次尋職", "性別、男、女"),
                new TableCategorizer.Input("表2 工作時數", "性別、男、女"),
                new TableCategorizer.Input(null, "男性")), cats, 0.6, "t");

        assertThat(r).extracting(TableCategorizer.Result::code).containsExactly("youth", "youth", "youth");
        assertThat(r).extracting(TableCategorizer.Result::source).containsExactly("RULE", "DOCUMENT", "DOCUMENT");
        // 沒有任何命中、沒有 Jev：判斷不了、待審
        TableCategorizer.Result none = new TableCategorizer(null)
                .categorize(List.of(new TableCategorizer.Input("表9 其他", "")), cats, 0.6, "t").getFirst();
        assertThat(none.code()).isNull();
        assertThat(none.review()).isTrue();
    }

    private static TableAligner.FactInput fact(List<String> rows, List<String> cols, String unit, String value) {
        return new TableAligner.FactInput(1, rows, cols, unit, new BigDecimal(value));
    }

    private static DimensionValueRow v(String value, String... synonyms) {
        return new DimensionValueRow(value, List.of(synonyms), null, null, null, null, "BUILTIN");
    }
}
