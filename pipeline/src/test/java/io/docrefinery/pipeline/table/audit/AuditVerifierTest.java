package io.docrefinery.pipeline.table.audit;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.pipeline.table.audit.AuditVerifier.Correction;
import io.docrefinery.pipeline.table.audit.AuditVerifier.Detail;
import io.docrefinery.pipeline.table.audit.AuditVerifier.Result;
import io.docrefinery.pipeline.table.audit.AuditVerifier.Verdict;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 稽核的 LLM 看原表確認：解析 LLM 回覆並用程式驗證。
 * 解析錯誤的修正值代回去要加總平衡（容許誤差與 SumCheck 相同）、標籤要對得上、數字要出現在區域文字層，否則降為 UNSURE。
 */
class AuditVerifierTest {

    private static BigDecimal d(String s) {
        return new BigDecimal(s);
    }

    /** 合計 100.0＝很滿意 29.1＋滿意 45.5＋普通 22.6＋不滿意 2.8；抽出時「普通」錯成 26.2 → 加總 103.6。 */
    private static final Detail DETAIL = new Detail("總計", d("100.0"), List.of(
            new Detail.Part("很滿意", d("29.1")), new Detail.Part("滿意", d("45.5")),
            new Detail.Part("普通", d("26.2")), new Detail.Part("不滿意", d("2.8"))));

    @Test
    void 解析錯誤且修正後加總平衡_採用建議() {
        String out = "```json\n{\"verdict\":\"PARSE_ERROR\",\"reason\":\"普通應為 22.6\",\"corrections\":[{\"label\":\"普通\",\"value\":\"22.6\"}]}\n```";
        Result r = AuditVerifier.evaluate(out, DETAIL, List.of());
        assertThat(r.verdict()).isEqualTo(Verdict.PARSE_ERROR);
        assertThat(r.corrections()).containsExactly(new Correction("普通", d("22.6")));
        assertThat(r.reason()).contains("22.6");
    }

    @Test
    void 標籤帶了提示詞的前綴與引號也認得() {
        String out = "{\"verdict\":\"PARSE_ERROR\",\"reason\":\"x\",\"corrections\":[{\"label\":\"細項「普通」\",\"value\":\"22.6\"}]}";
        Result r = AuditVerifier.evaluate(out, DETAIL, List.of());
        assertThat(r.verdict()).isEqualTo(Verdict.PARSE_ERROR);
        assertThat(r.corrections()).containsExactly(new Correction("普通", d("22.6")));
    }

    @Test
    void 標籤是階層路徑時_只寫最後一段也認得_但要唯一() {
        Detail nested = new Detail("加班 > 小計", d("10.0"), List.of(
                new Detail.Part("加班 > 有補休", d("6.0")), new Detail.Part("加班 > 超過限額", d("5.0"))));
        String out = "{\"verdict\":\"PARSE_ERROR\",\"reason\":\"x\",\"corrections\":[{\"label\":\"超過限額\",\"value\":\"4.0\"}]}";
        Result r = AuditVerifier.evaluate(out, nested, List.of());
        assertThat(r.verdict()).isEqualTo(Verdict.PARSE_ERROR);
        assertThat(r.corrections()).containsExactly(new Correction("加班 > 超過限額", d("4.0")));
    }

    @Test
    void 修正後仍不平衡_降為不確定() {
        String out = "{\"verdict\":\"PARSE_ERROR\",\"reason\":\"x\",\"corrections\":[{\"label\":\"普通\",\"value\":\"24.0\"}]}";
        Result r = AuditVerifier.evaluate(out, DETAIL, List.of());
        assertThat(r.verdict()).isEqualTo(Verdict.UNSURE);
        assertThat(r.reason()).contains("加總");
    }

    @Test
    void 修正的標籤不在這筆發現裡_降為不確定() {
        String out = "{\"verdict\":\"PARSE_ERROR\",\"reason\":\"x\",\"corrections\":[{\"label\":\"其他\",\"value\":\"22.6\"}]}";
        assertThat(AuditVerifier.evaluate(out, DETAIL, List.of()).verdict()).isEqualTo(Verdict.UNSURE);
    }

    @Test
    void 文字層有數字但建議值沒出現_降為不確定() {
        String out = "{\"verdict\":\"PARSE_ERROR\",\"reason\":\"x\",\"corrections\":[{\"label\":\"普通\",\"value\":\"22.6\"}]}";
        Result r = AuditVerifier.evaluate(out, DETAIL, List.of("總計 100.0 很滿意 29.1 滿意 45.5 普通 26.2 不滿意 2.8"));
        assertThat(r.verdict()).isEqualTo(Verdict.UNSURE);
        assertThat(AuditVerifier.evaluate(out, DETAIL, List.of("普通 22.6")).verdict()).isEqualTo(Verdict.PARSE_ERROR);
    }

    @Test
    void 原表如此直接採信_回覆壞掉為不確定() {
        String ok = "{\"verdict\":\"SOURCE_AS_IS\",\"reason\":\"圖上數字本身就加不起來\",\"corrections\":[]}";
        assertThat(AuditVerifier.evaluate(ok, DETAIL, List.of()).verdict()).isEqualTo(Verdict.SOURCE_AS_IS);
        assertThat(AuditVerifier.evaluate("看不清楚", DETAIL, List.of()).verdict()).isEqualTo(Verdict.UNSURE);
        assertThat(AuditVerifier.evaluate("{\"verdict\":\"WHAT\"}", DETAIL, List.of()).verdict()).isEqualTo(Verdict.UNSURE);
    }

    @Test
    void 提示詞包含表名與每一格() {
        String p = AuditVerifier.prompt("表8 滿意情形", DETAIL);
        assertThat(p).contains("表8 滿意情形", "總計", "100.0", "普通", "26.2", "PARSE_ERROR", "SOURCE_AS_IS", "UNSURE");
    }

    @Test
    void 加總平衡判斷沿用SumCheck的容許誤差() {
        assertThat(SumCheck.balances(d("100.0"), List.of(d("29.1"), d("45.5"), d("22.6"), d("2.8")))).isTrue();
        assertThat(SumCheck.balances(d("100.0"), List.of(d("29.1"), d("45.5"), d("22.7"), d("2.8")))).isTrue();
        assertThat(SumCheck.balances(d("100.0"), List.of(d("29.1"), d("45.5"), d("26.2"), d("2.8")))).isFalse();
    }
}
