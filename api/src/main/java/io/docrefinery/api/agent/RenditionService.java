package io.docrefinery.api.agent;

import io.docrefinery.mcp.agent.QueryAgentPorts;
import io.docrefinery.pipeline.retrieval.RetrievalModels;
import io.docrefinery.storage.query.QueryRunStore;
import io.docrefinery.storage.report.ReportRenditionStore;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 查詢的產出（加產一份）：使用者勾選「種類＋範本」→ 排入 report_rendition → 背景工作認領後，
 * 用原查詢的回答與來源（outcome.answer／sources）照指定範本重排版面。不重新檢索、不改寫回答，
 * 數字一樣要對得到引用資料（ReportComposer 內的驗證）。
 */
public class RenditionService {

    private static final Logger log = LoggerFactory.getLogger(RenditionService.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** 目前支援的種類（之後加 DECK、DOCX…）。 */
    public static final List<String> KINDS = List.of("REPORT");
    /** 產生中超過這麼久視為中斷，放回排隊。 */
    private static final Duration STALE = Duration.ofMinutes(10);

    private final ReportRenditionStore store;
    private final QueryRunStore runs;
    /** 報告排版（沒有 LLM 時回 null） */
    private final Supplier<ReportComposer> composer;
    private final Clock clock;

    /** 要產的一份：種類與範本代號（自由版型為 {@link ReportComposer#FREE}）。 */
    public record Item(String kind, String template) {
    }

    /** 給前端：spec 為已解析的 JSON。 */
    public record View(UUID id, String kind, String template, String theme, String status, JsonNode spec, String note,
                       java.time.Instant updatedAt) {
    }

    public RenditionService(ReportRenditionStore store, QueryRunStore runs, Supplier<ReportComposer> composer, Clock clock) {
        this.store = store;
        this.runs = runs;
        this.composer = composer;
        this.clock = clock;
    }

    /**
     * 排入要產的組合（同一組合已存在就不重複；regenerate 時重新產生已完成或失敗的）。
     *
     * @throws IllegalArgumentException 不支援的種類或不認得的範本
     */
    public void request(UUID runId, List<Item> items, boolean regenerate) {
        check(items);
        for (Item i : items) {
            store.request(runId, i.kind(), i.template(), null, regenerate, clock.instant());
        }
    }

    /**
     * 檢查種類與範本。
     *
     * @throws IllegalArgumentException 不支援的種類或不認得的範本
     */
    public void check(List<Item> items) {
        for (Item i : items) {
            if (!KINDS.contains(i.kind())) {
                throw new IllegalArgumentException("不支援的產出種類：" + i.kind());
            }
            boolean known = ReportComposer.FREE.equals(i.template())
                    || ReportTemplates.builtins().stream().anyMatch(t -> t.key().equals(i.template()));
            if (!known) {
                throw new IllegalArgumentException("不認得的範本：" + i.template());
            }
        }
    }

    /** 一個查詢的所有產出。 */
    public List<View> list(UUID runId) {
        return store.list(runId).stream().map(r -> new View(r.id(), r.kind(), r.templateKey(), r.theme(), r.status(),
                r.specJson() == null ? null : JSON.readTree(r.specJson()), r.note(), r.updatedAt())).toList();
    }

    /** 把中斷的放回排隊（每輪開始時呼叫）。 */
    public void resetStale() {
        int n = store.resetStale(clock.instant().minus(STALE), clock.instant());
        if (n > 0) {
            log.info("放回排隊的中斷產出：{} 份", n);
        }
    }

    /** 認領並產生下一份；沒有可做的回 false。 */
    public boolean processNext() {
        var next = store.claimNext(clock.instant());
        if (next.isEmpty()) {
            return false;
        }
        ReportRenditionStore.Row r = next.get();
        try {
            process(r);
        } catch (RuntimeException e) {
            log.warn("產出 {} 失敗", r.id(), e);
            store.finish(r.id(), "FAILED", null, "產生時發生錯誤：" + e.getMessage(), clock.instant());
        }
        return true;
    }

    private void process(ReportRenditionStore.Row r) {
        ReportComposer c = composer.get();
        if (c == null) {
            store.finish(r.id(), "FAILED", null, "未設定 LLM，無法產生", clock.instant());
            return;
        }
        QueryRunStore.Run run = runs.get(r.runId()).orElse(null);
        JsonNode outcome = run == null || run.outcomeJson() == null ? null : JSON.readTree(run.outcomeJson());
        if (run == null || !"ANSWERED".equals(run.status()) || outcome == null || !"ANSWER".equals(outcome.path("kind").asString(""))) {
            store.finish(r.id(), "FAILED", null, "查詢沒有產生回答（可能在反問或失敗），無法產生", clock.instant());
            return;
        }
        QueryAgentPorts.Report rep = c.composeWith("rendition:" + r.id(), r.templateKey(), run.question(),
                run.questionType(), ReportComposer.answerBody(outcome.path("answer").asString("")), contexts(outcome));
        if (rep.spec() == null) {
            store.finish(r.id(), "FAILED", null, rep.note(), clock.instant());
        } else {
            store.finish(r.id(), "DONE", JSON.writeValueAsString(rep.spec()), rep.note(), clock.instant());
        }
    }

    /** 由查詢結果的來源還原送進回答的資料（編號＝順序，與回答的〔n〕一致）。 */
    static List<RetrievalModels.Context> contexts(JsonNode outcome) {
        List<RetrievalModels.Context> out = new ArrayList<>();
        for (JsonNode s : outcome.path("sources")) {
            List<String> blocks = new ArrayList<>();
            s.path("blockIds").forEach(b -> blocks.add(b.asString()));
            out.add(new RetrievalModels.Context(s.path("kind").asString(), uuid(s.path("documentId")),
                    s.path("sourceName").asString(""), s.path("pageFrom").asInt(0), s.path("pageTo").asInt(0),
                    s.path("label").isNull() ? null : s.path("label").asString(null), s.path("text").asString(""),
                    s.path("tokens").asInt(0), uuid(s.path("chunkId")),
                    s.path("chunkKind").isNull() ? null : s.path("chunkKind").asString(null), List.copyOf(blocks)));
        }
        return out;
    }

    private static UUID uuid(JsonNode n) {
        return n.isMissingNode() || n.isNull() ? null : UUID.fromString(n.asString());
    }
}
