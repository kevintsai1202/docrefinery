package io.docrefinery.api.table;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.docrefinery.core.profile.TableRules;
import io.docrefinery.core.profile.TableType;
import org.junit.jupiter.api.Test;

/**
 * 表格規則 JSON：內建預設可解析、格式錯誤與正規表示式錯誤給出可讀訊息、沒有內建規則的領域不入庫。
 */
class TableRulesJsonTest {

    @Test
    void builtInGovStatisticsRules() {
        TableRules rules = TableRulesJson.parse(TableRulesJson.defaultFor("gov-statistics"));

        assertThat(rules.enabled()).isTrue();
        assertThat(rules.types()).extracting(TableType::id).containsExactly("time-series", "indicator-trend", "cross-tab");
        assertThat(rules.labelUnits()).contains("%", "千人", "戶");
        assertThat(rules.titlePatterns()).hasSize(2);
        assertThat(rules.unitPatterns()).isNotEmpty();
    }

    @Test
    void unknownDomainHasNoRules() {
        assertThat(TableRulesJson.parse(TableRulesJson.defaultFor("no-such-domain")).enabled()).isFalse();
    }

    @Test
    void invalidInputGivesReadableMessage() {
        assertThatThrownBy(() -> TableRulesJson.parse("{不是 JSON")).hasMessageContaining("不是合法的 JSON");
        assertThatThrownBy(() -> TableRulesJson.parse("{\"unitPatterns\":[\"([未關閉\"]}"))
                .hasMessageContaining("正規表示式有誤");
        assertThatThrownBy(() -> TableRulesJson.parse("{\"types\":[{\"id\":\"x\"}]}"))
                .hasMessageContaining("id 與 name");
    }

    @Test
    void normalizeKeepsContentAndIndents() {
        String n = TableRulesJson.normalize("{\"types\":[{\"id\":\"a\",\"name\":\"甲\",\"rowKeywords\":[\"男\"]}]}");

        assertThat(n).contains("\n").contains("\"rowKeywords\"");
        assertThat(TableRulesJson.parse(n).types().getFirst().rowKeywords()).containsExactly("男");
    }
}
