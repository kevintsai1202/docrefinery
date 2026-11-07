package io.docrefinery.api.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.docrefinery.storage.schema.CategoryRow;
import io.docrefinery.storage.schema.DimensionRow;
import io.docrefinery.storage.schema.DimensionValueRow;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 表格種類與維度：內建範本可載入且自洽、輸入驗證給出可讀訊息。
 */
class ProjectSchemaServiceTest {

    /** 政府統計範本：種類與維度齊全，改制資料一致（改制後的值都存在、臺北縣對到新北市）。 */
    @Test
    void govStatisticsTemplateIsConsistent() {
        ProjectSchemaService.Template t = ProjectSchemaService.template("gov-statistics");

        assertThat(t.categories()).extracting(CategoryRow::code).contains("manpower", "wage", "family-income");
        assertThat(t.dimensions()).extracting(DimensionRow::code)
                .containsExactly("region", "sex", "age_group", "education", "marital", "industry", "occupation");
        DimensionRow region = t.dimensions().getFirst();
        assertThat(region.values()).hasSize(27);
        DimensionValueRow taipeiCounty = region.values().stream().filter(v -> v.value().equals("臺北縣"))
                .findFirst().orElseThrow();
        assertThat(taipeiCounty.replacedBy()).isEqualTo("新北市");
        assertThat(taipeiCounty.validTo()).isEqualTo(LocalDate.of(2010, 12, 24));
        assertThat(region.values().stream().filter(v -> v.value().equals("臺北市")).findFirst().orElseThrow()
                .synonyms()).contains("台北市", "北市");
        // 有歧義的簡稱不放：「新竹」「嘉義」可能是縣或市
        assertThat(region.values()).allSatisfy(v -> assertThat(v.synonyms()).doesNotContain("新竹", "嘉義"));
        // 預期維度都存在
        List<String> codes = t.dimensions().stream().map(DimensionRow::code).toList();
        assertThat(t.categories()).allSatisfy(c -> assertThat(codes).containsAll(c.expectedDimensions()));
    }

    @Test
    void unknownDomainHasEmptyTemplate() {
        assertThat(ProjectSchemaService.template("no-such").categories()).isEmpty();
    }

    @Test
    void validationMessages() {
        assertThatThrownBy(() -> ProjectSchemaService.validateCategories(List.of(
                new CategoryRow("Bad Code", "甲", null, List.of(), List.of(), "USER"))))
                .hasMessageContaining("代碼");
        assertThatThrownBy(() -> ProjectSchemaService.validateCategories(List.of(
                new CategoryRow("a", "甲", null, List.of(), List.of(), "USER"),
                new CategoryRow("b", "甲", null, List.of(), List.of(), "USER"))))
                .hasMessageContaining("重複");
        // 同義詞同時屬於兩個標準值
        assertThatThrownBy(() -> ProjectSchemaService.validateDimensions(List.of(new DimensionRow("region", "縣市",
                null, false, "USER", List.of(value("臺北市", "北市", null), value("新北市", "北市", null))))))
                .hasMessageContaining("「北市」");
        // 改制後的值不存在
        assertThatThrownBy(() -> ProjectSchemaService.validateDimensions(List.of(new DimensionRow("region", "縣市",
                null, false, "USER", List.of(value("臺北縣", null, "新北市"))))))
                .hasMessageContaining("不在標準值中");
    }

    private static DimensionValueRow value(String v, String synonym, String replacedBy) {
        return new DimensionValueRow(v, synonym == null ? List.of() : List.of(synonym), null, null, null, replacedBy,
                "USER");
    }
}
