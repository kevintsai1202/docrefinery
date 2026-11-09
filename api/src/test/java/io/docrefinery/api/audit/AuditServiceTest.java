package io.docrefinery.api.audit;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.pipeline.table.audit.SumCheck;
import java.math.BigDecimal;
import java.util.List;
import io.docrefinery.pipeline.table.audit.AuditVerifier;
import io.docrefinery.storage.audit.AuditStore;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 原因判斷後的狀態：非錯誤且信心足夠才自動排除；解析錯誤或信心不足留待人工覆核。 */
class AuditServiceTest {

    @Test
    void autoClearsOnlyConfidentNonErrors() {
        assertThat(AuditService.status("ROUNDING", 0.8, 0.7)).isEqualTo("AUTO_CLEARED");
        assertThat(AuditService.status("SOURCE_AS_IS", 0.69, 0.7)).isEqualTo("OPEN");
        assertThat(AuditService.status("PARSE_ERROR", 0.99, 0.7)).isEqualTo("OPEN");
    }

    @Test
    void incompleteWhenContinuedOrSystematicallyShort() {
        var shortBy = finding("10");
        var over = finding("-10");
        var tiny = finding("0.1");
        // 表名有「續」且加不滿
        assertThat(AuditService.incomplete("表9 退休年齡(續完)", List.of(shortBy), shortBy)).isTrue();
        assertThat(AuditService.incomplete("表9 退休年齡(續完)", List.of(over), over)).isFalse();
        // 差距很小（四捨五入）不算
        assertThat(AuditService.incomplete("表9 退休年齡(續完)", List.of(tiny), tiny)).isFalse();
        // 同一張表三筆以上、全部加不滿
        assertThat(AuditService.incomplete("表21", List.of(shortBy, shortBy, shortBy), shortBy)).isTrue();
        assertThat(AuditService.incomplete("表21", List.of(shortBy, shortBy), shortBy)).isFalse();
        assertThat(AuditService.incomplete("表21", List.of(shortBy, shortBy, over), shortBy)).isFalse();
    }

    /** 明細 JSON（與 AuditService.detail 相同格式）。 */
    private static final String DETAIL = """
            {"totalLabel":"總計","total":100.0,"sum":103.6,"diff":-3.6,
             "parts":[{"label":"很滿意","row":2,"col":1,"value":29.1},{"label":"滿意","row":2,"col":2,"value":45.5},
                      {"label":"普通","row":2,"col":3,"value":26.2},{"label":"不滿意","row":2,"col":4,"value":2.8}]}
            """;

    @Test
    void 明細轉成驗證用的格子() {
        AuditVerifier.Detail d = AuditService.toDetail(DETAIL);
        assertThat(d.totalLabel()).isEqualTo("總計");
        assertThat(d.total()).isEqualByComparingTo("100.0");
        assertThat(d.parts()).extracting(AuditVerifier.Detail.Part::label).containsExactly("很滿意", "滿意", "普通", "不滿意");
    }

    @Test
    void 建議修正對應回格子位置_合計格用發現本身的位置() {
        var r = new AuditVerifier.Result(AuditVerifier.Verdict.PARSE_ERROR, "普通應為 22.6",
                List.of(new AuditVerifier.Correction("普通", new BigDecimal("22.6"))));
        assertThat(AuditService.suggestJson(r, DETAIL, 2, 0)).contains("\"label\":\"普通\"", "\"row\":2", "\"col\":3", "22.6");
        var t = new AuditVerifier.Result(AuditVerifier.Verdict.PARSE_ERROR, "x",
                List.of(new AuditVerifier.Correction("總計", new BigDecimal("103.6"))));
        assertThat(AuditService.suggestJson(t, DETAIL, 2, 0)).contains("\"row\":2", "\"col\":0");
        assertThat(AuditService.suggestJson(new AuditVerifier.Result(AuditVerifier.Verdict.UNSURE, "x", List.of()), DETAIL, 2, 0)).isNull();
    }

    @Test
    void 原表如此才自動排除_其餘維持待覆核() {
        assertThat(AuditService.verifyStatus(AuditVerifier.Verdict.SOURCE_AS_IS)).isEqualTo("AUTO_CLEARED");
        assertThat(AuditService.verifyStatus(AuditVerifier.Verdict.PARSE_ERROR)).isEqualTo("OPEN");
        assertThat(AuditService.verifyStatus(AuditVerifier.Verdict.UNSURE)).isEqualTo("OPEN");
    }

    @Test
    void 待確認的項目逐一交給LLM並寫回_關閉時不呼叫() {
        AuditStore store = mock(AuditStore.class);
        io.docrefinery.api.settings.RuntimeSettings settings = mock(io.docrefinery.api.settings.RuntimeSettings.class);
        UUID project = UUID.randomUUID();
        UUID fid = UUID.randomUUID();
        var f = new AuditStore.Finding(fid, UUID.randomUUID(), UUID.randomUUID(), "a.pdf", "表8", 7, "SUM_MISMATCH",
                "ROW", 2, 0, DETAIL, "PARSE_ERROR", 0.9, "OPEN", null, null, null, null);
        when(store.toVerify(eq(project), anyInt())).thenReturn(List.of(new AuditStore.VerifyTarget(f, 7, "{}", "key")));
        when(settings.getBool("audit.llm-verify", project)).thenReturn(true);
        AuditService svc = new AuditService(store, null, null, settings, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
        svc.setLlmCheck((t, d) -> new AuditVerifier.Result(AuditVerifier.Verdict.SOURCE_AS_IS, "原表加不起來", List.of()));

        assertThat(svc.verifyPending(project)).isEqualTo(1);
        verify(store).verify(eq(fid), eq("SOURCE_AS_IS"), eq("原表加不起來"), eq(null), eq("AUTO_CLEARED"), any());

        when(settings.getBool("audit.llm-verify", project)).thenReturn(false);
        AuditStore store2 = mock(AuditStore.class);
        AuditService off = new AuditService(store2, null, null, settings, Clock.systemUTC());
        off.setLlmCheck((t, d) -> { throw new AssertionError("關閉時不應呼叫"); });
        assertThat(off.verifyPending(project)).isZero();
        verify(store2, never()).toVerify(any(), anyInt());
    }

    private static SumCheck.Finding finding(String diff) {
        return new SumCheck.Finding(SumCheck.Axis.ROW, 1, 1, "總計", new BigDecimal("100"), BigDecimal.ONE,
                new BigDecimal(diff), List.of());
    }
}
