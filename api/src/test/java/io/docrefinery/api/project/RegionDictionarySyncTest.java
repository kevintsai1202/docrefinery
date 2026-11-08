package io.docrefinery.api.project;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.storage.schema.DimensionRow;
import io.docrefinery.storage.schema.DimensionValueRow;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 公開資料更新字典（不連外，以假資料驗證比對與合併）：缺的縣市補上、改制前縣市只列出不刪、
 * 行政區以「縣市＋區名」為值，重名區名不加同義詞，使用者手動值保留。
 */
class RegionDictionarySyncTest {

    private static RegionDictionarySync.Source source() {
        Map<String, List<String>> towns = new LinkedHashMap<>();
        towns.put("臺中市", List.of("大里區", "中區"));
        towns.put("臺南市", List.of("中西區", "東區"));
        towns.put("嘉義市", List.of("東區", "西區"));
        return new RegionDictionarySync.Source(towns);
    }

    private static ProjectSchemaService.SchemaView schema() {
        return new ProjectSchemaService.SchemaView(List.of(), List.of(
                new DimensionRow("region", "縣市", null, false, "TEMPLATE", List.of(
                        new DimensionValueRow("臺中市", List.of("台中市"), null, null, null, null, "BUILTIN"),
                        new DimensionValueRow("臺南市", List.of(), null, null, null, null, "BUILTIN"),
                        new DimensionValueRow("臺北縣", List.of(), null, null, null, "臺中市", "BUILTIN"))),
                new DimensionRow("district", "行政區", null, false, "USER", List.of(
                        new DimensionValueRow("臺中市大里區", List.of(), "臺中市", null, null, null, "USER")))));
    }

    @Test
    void diffListsAddedAndMissing() {
        RegionDictionarySync.Diff d = RegionDictionarySync.diff(schema(), source());

        assertThat(d.addedRegions()).containsExactly("嘉義市");
        assertThat(d.missingRegions()).containsExactly("臺北縣");
        assertThat(d.totalDistricts()).isEqualTo(6);
        assertThat(d.addedDistricts()).isEqualTo(5);
        assertThat(d.ambiguousNames()).containsExactly("東區");
    }

    @Test
    void mergeKeepsUserValuesAndSkipsAmbiguousSynonyms() {
        List<DimensionRow> merged = RegionDictionarySync.merged(schema(), source());

        DimensionRow region = merged.stream().filter(x -> x.code().equals("region")).findFirst().orElseThrow();
        assertThat(region.values()).extracting(DimensionValueRow::value).contains("嘉義市", "臺北縣");
        DimensionRow district = merged.stream().filter(x -> x.code().equals("district")).findFirst().orElseThrow();
        assertThat(district.values()).extracting(DimensionValueRow::value)
                .contains("臺中市大里區", "臺中市中區", "臺南市東區", "嘉義市東區");
        // 使用者手動值保留（不重複建立）
        assertThat(district.values().stream().filter(v -> v.value().equals("臺中市大里區")).count()).isEqualTo(1);
        DimensionValueRow east = district.values().stream().filter(v -> v.value().equals("臺南市東區")).findFirst()
                .orElseThrow();
        assertThat(east.synonyms()).isEmpty();
        assertThat(east.parentValue()).isEqualTo("臺南市");
        DimensionValueRow westCentral = district.values().stream().filter(v -> v.value().equals("臺南市中西區"))
                .findFirst().orElseThrow();
        assertThat(westCentral.synonyms()).containsExactly("中西區");
        // 合併結果須通過字典驗證（同義詞不衝突、改制目標存在）
        ProjectSchemaService.validateDimensions(merged);
    }

    /** 重新對齊的範圍：只看新增的值與同義詞（既有值不列入）。 */
    @Test
    void addedLabelsListsOnlyNewValuesAndSynonyms() {
        List<DimensionRow> merged = RegionDictionarySync.merged(schema(), source());

        List<String> labels = RegionDictionarySync.addedLabels(schema(), merged);

        assertThat(labels).contains("嘉義市", "臺中市中區", "臺南市中西區", "中西區", "嘉義市西區", "西區")
                .doesNotContain("臺中市", "台中市", "臺中市大里區", "東區");
    }
}
