package io.docrefinery.api.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.docrefinery.mcp.agent.QueryAgentPorts;
import io.docrefinery.pipeline.retrieval.RetrievalModels;
import io.docrefinery.storage.query.QueryRunStore;
import io.docrefinery.storage.report.ReportRenditionStore;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** 加產一份：排入、認領後用原查詢的回答與來源照指定範本重排；查詢沒有回答時標失敗。 */
class RenditionServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-10T00:00:00Z");
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final ReportRenditionStore store = mock(ReportRenditionStore.class);
    private final QueryRunStore runs = mock(QueryRunStore.class);
    private final ReportComposer composer = mock(ReportComposer.class);
    private final RenditionService service = new RenditionService(store, runs, () -> composer, clock);
    private final UUID runId = UUID.randomUUID();

    /** 實際查詢的結果（logs/run-d467.json 的 outcome：18 個來源，含表格重點）。 */
    private static String outcome() throws IOException {
        try (InputStream in = RenditionServiceTest.class.getResourceAsStream("/fixtures/query-outcome.json")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private QueryRunStore.Run run(String status, String outcome) {
        return new QueryRunStore.Run(runId, UUID.randomUUID(), "比較 112 年與 113 年", "{}", status, "TREND", null,
                outcome, null, NOW, NOW);
    }

    private ReportRenditionStore.Row queued(String template) {
        return new ReportRenditionStore.Row(UUID.randomUUID(), runId, "REPORT", template, null, "RUNNING", null, null, NOW, NOW);
    }

    @Test
    void 排入時檢查種類與範本() {
        service.request(runId, List.of(new RenditionService.Item("REPORT", "two-period"), new RenditionService.Item("REPORT", "free")), false);
        verify(store).request(runId, "REPORT", "two-period", null, false, NOW);
        verify(store).request(runId, "REPORT", "free", null, false, NOW);
        assertThatThrownBy(() -> service.request(runId, List.of(new RenditionService.Item("REPORT", "nope")), false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.request(runId, List.of(new RenditionService.Item("DECK", "free")), false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void 用原查詢的回答與來源照指定範本產生() throws IOException {
        ReportRenditionStore.Row r = queued("two-period");
        when(store.claimNext(NOW)).thenReturn(Optional.of(r));
        when(runs.get(runId)).thenReturn(Optional.of(run("ANSWERED", outcome())));
        when(composer.composeWith(anyString(), eq("two-period"), anyString(), eq("TREND"), anyString(), any()))
                .thenReturn(new QueryAgentPorts.Report(Map.of("root", "r", "elements", Map.of()), "版型：兩期比較"));

        assertThat(service.processNext()).isTrue();

        ArgumentCaptor<List<RetrievalModels.Context>> ctx = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<String> answer = ArgumentCaptor.forClass(String.class);
        verify(composer).composeWith(eq("rendition:" + r.id()), eq("two-period"), eq("比較 112 年與 113 年"), eq("TREND"),
                answer.capture(), ctx.capture());
        assertThat(ctx.getValue()).hasSize(18);
        RetrievalModels.Context c18 = ctx.getValue().get(17);
        assertThat(c18.kind()).isEqualTo("TABLE_SUMMARY");
        assertThat(c18.sourceName()).isNotBlank();
        assertThat(c18.text()).startsWith("{");
        assertThat(answer.getValue()).isNotBlank().doesNotStartWith("（依據不足");
        verify(store).finish(eq(r.id()), eq("DONE"), anyString(), eq("版型：兩期比較"), eq(NOW));
    }

    @Test
    void 範本填不起來時標失敗並記原因() throws IOException {
        ReportRenditionStore.Row r = queued("two-period");
        when(store.claimNext(NOW)).thenReturn(Optional.of(r));
        when(runs.get(runId)).thenReturn(Optional.of(run("ANSWERED", outcome())));
        when(composer.composeWith(anyString(), anyString(), anyString(), any(), anyString(), any()))
                .thenReturn(new QueryAgentPorts.Report(null, "必要元素不足（缺 d）"));
        service.processNext();
        verify(store).finish(r.id(), "FAILED", null, "必要元素不足（缺 d）", NOW);
    }

    @Test
    void 查詢沒有回答_例如反問_標失敗不呼叫LLM() {
        ReportRenditionStore.Row r = queued("free");
        when(store.claimNext(NOW)).thenReturn(Optional.of(r));
        when(runs.get(runId)).thenReturn(Optional.of(run("CLARIFY", "{\"kind\":\"CLARIFY\"}")));
        service.processNext();
        verify(store).finish(eq(r.id()), eq("FAILED"), isNull(), anyString(), eq(NOW));
        verify(composer, never()).composeWith(any(), any(), any(), any(), any(), any());
    }

    @Test
    void 沒有LLM時標失敗() {
        RenditionService noLlm = new RenditionService(store, runs, () -> null, clock);
        ReportRenditionStore.Row r = queued("free");
        when(store.claimNext(NOW)).thenReturn(Optional.of(r));
        noLlm.processNext();
        verify(store).finish(eq(r.id()), eq("FAILED"), isNull(), eq("未設定 LLM，無法產生"), eq(NOW));
    }

    @Test
    void 沒有排隊的就回false() {
        when(store.claimNext(NOW)).thenReturn(Optional.empty());
        assertThat(service.processNext()).isFalse();
    }
}
