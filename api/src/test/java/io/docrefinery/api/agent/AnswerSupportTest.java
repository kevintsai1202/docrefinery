package io.docrefinery.api.agent;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.api.agent.AnswerSupport.Claim;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** 回答拆成可逐一判斷的主張：句子與表格列，各帶引用編號；標題、分隔列、純「資料中沒有」不判斷。 */
class AnswerSupportTest {

    @Test
    void 句子與表格列各成一條並帶引用編號() {
        String answer = """
                （依據不足：回答與資料的對應度 0.14，請以下方來源核對）

                直接回答：113年滿意比率為74.6%〔1〕，與112年持平〔3〕。很滿意由26.5%升至29.1%〔1〕〔3〕。

                | 滿意程度 | 112年 | 113年 |
                | --- | --- | --- |
                | 很滿意 | 26.5%〔3〕 | 29.1%〔1〕 |

                補充說明：
                * 113年普通比例，資料中沒有。
                """;
        List<Claim> claims = AnswerSupport.claims(answer);
        assertThat(claims).extracting(Claim::text).containsExactly(
                "直接回答：113年滿意比率為74.6%〔1〕，與112年持平〔3〕。",
                "很滿意由26.5%升至29.1%〔1〕〔3〕。",
                "很滿意 | 26.5%〔3〕 | 29.1%〔1〕");
        assertThat(claims).extracting(Claim::cited).containsExactly(Set.of(1, 3), Set.of(1, 3), Set.of(1, 3));
    }

    @Test
    void 沒有數字也沒有引用的句子不判斷() {
        assertThat(AnswerSupport.claims("以下整理兩年的變化。\n\n資料中沒有地區細分。")).isEmpty();
    }

    @Test
    void 有數字但沒引用的句子仍要判斷() {
        assertThat(AnswerSupport.claims("主因是基本工資調升 5%。")).extracting(Claim::cited).containsExactly(Set.of());
    }

    @Test
    void 某一句判斷失敗時略過該句_其他照算() {
        io.docrefinery.llm.jev.JevClient jev = org.mockito.Mockito.mock(io.docrefinery.llm.jev.JevClient.class);
        org.mockito.Mockito.when(jev.ask(org.mockito.ArgumentMatchers.eq("query-support"),
                org.mockito.ArgumentMatchers.argThat(m -> String.valueOf(m.get("claim")).contains("壞")),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenThrow(new IllegalStateException("Jev 暫時失敗"));
        org.mockito.Mockito.when(jev.ask(org.mockito.ArgumentMatchers.eq("query-support"),
                org.mockito.ArgumentMatchers.argThat(m -> !String.valueOf(m.get("claim")).contains("壞")),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(java.util.Map.of("supported", new io.docrefinery.llm.jev.JevAnswer.Noul(0.8)));
        Double s = AnswerSupport.judge(jev, "好的 1%〔1〕。壞的 2%〔1〕。", n -> "資料", "資料", null);
        assertThat(s).isEqualTo(0.8);
    }
}
