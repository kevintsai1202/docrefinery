package io.docrefinery.api.web;

import io.docrefinery.api.agent.QueryService;
import io.docrefinery.storage.query.QueryRunStore;
import java.io.IOException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.json.JsonMapper;

/**
 * 查詢 agent（RAG 階段 4）：提問（非同步，回 run id）、取執行紀錄、SSE 即時推送每一步。
 */
@RestController
public class QueryController {

    private static final Duration POLL = Duration.ofSeconds(1);
    private static final Duration MAX = Duration.ofMinutes(10);

    private final ObjectProvider<QueryService> service;
    private final QueryRunStore runs;
    private final io.docrefinery.api.project.ProjectService projects;
    private final ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor();
    private final JsonMapper json = JsonMapper.builder().build();

    /** 加產一份（同一查詢照其他範本多產幾份）。 */
    private final io.docrefinery.api.agent.RenditionService renditions;

    public QueryController(ObjectProvider<QueryService> service, QueryRunStore runs,
            io.docrefinery.api.project.ProjectService projects, io.docrefinery.api.agent.RenditionService renditions) {
        this.service = service;
        this.runs = runs;
        this.projects = projects;
        this.renditions = renditions;
    }

    /**
     * 提問。
     *
     * @param answers  對上一次反問的補充（例如 {"period": "2024 年"}）
     * @param strategy   指定策略（precise、section、trend、full；不填由 agent 判斷）
     * @param renditions 另外要產的樣式（可為 null）；查詢結束後由背景工作產生
     */
    public record AskRequest(String question, Map<String, String> answers, String strategy,
                             List<io.docrefinery.api.agent.RenditionService.Item> renditions) {
    }

    /** 加產的請求。regenerate：已完成或失敗的也重新產生。 */
    public record RenditionRequest(List<io.docrefinery.api.agent.RenditionService.Item> items, boolean regenerate) {
    }

    @PostMapping("/api/v1/projects/{id}/query")
    public Map<String, Object> ask(@PathVariable UUID id, @RequestBody AskRequest body) {
        if (projects.find(id).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到專案：" + id);
        }
        if (body.question() == null || body.question().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "問題不可空白");
        }
        QueryService s = service.getIfAvailable();
        if (s == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "未設定向量模型，無法查詢");
        }
        if (body.renditions() != null && !body.renditions().isEmpty()) {
            validate(body.renditions());
        }
        UUID runId = s.ask(id, body.question().strip(), body.answers(), body.strategy());
        if (body.renditions() != null && !body.renditions().isEmpty()) {
            renditions.request(runId, body.renditions(), false);
        }
        return Map.of("runId", runId);
    }

    /** 這個查詢的所有產出（不含查詢自動產生的那份，那份在 outcome.report）。 */
    @GetMapping("/api/v1/query-runs/{runId}/renditions")
    public List<io.docrefinery.api.agent.RenditionService.View> renditions(@PathVariable UUID runId) {
        view(runId);
        return renditions.list(runId);
    }

    /** 加產一份或多份（同組合不重複；regenerate 時重新產生）。 */
    @PostMapping("/api/v1/query-runs/{runId}/renditions")
    public List<io.docrefinery.api.agent.RenditionService.View> requestRenditions(@PathVariable UUID runId,
            @RequestBody RenditionRequest body) {
        view(runId);
        if (body.items() == null || body.items().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "沒有選擇要產生的樣式");
        }
        validate(body.items());
        renditions.request(runId, body.items(), body.regenerate());
        return renditions.list(runId);
    }

    /** 先檢查種類與範本（不合法回 400，不排入任何一份）。 */
    private void validate(List<io.docrefinery.api.agent.RenditionService.Item> items) {
        try {
            renditions.check(items);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    @GetMapping("/api/v1/projects/{id}/query-runs")
    public List<QueryRunStore.Run> list(@PathVariable UUID id) {
        return runs.list(id, 30);
    }

    @GetMapping("/api/v1/query-runs/{runId}")
    public Map<String, Object> get(@PathVariable UUID runId) {
        return view(runId);
    }

    /** 即時推送：事件 run（執行紀錄與步驟，有變才送）；結束（非 RUNNING）後送 done 並關閉。 */
    @GetMapping(value = "/api/v1/query-runs/{runId}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(@PathVariable UUID runId) {
        view(runId);
        SseEmitter emitter = new SseEmitter(MAX.toMillis());
        pool.submit(() -> {
            Map<String, Object> last = null;
            long deadline = System.nanoTime() + MAX.toNanos();
            try {
                while (System.nanoTime() < deadline) {
                    Map<String, Object> now = view(runId);
                    if (!Objects.equals(now, last)) {
                        emitter.send(SseEmitter.event().name("run").data(now, MediaType.APPLICATION_JSON));
                        last = now;
                    }
                    if (!"RUNNING".equals(((QueryRunStore.Run) now.get("run")).status())) {
                        emitter.send(SseEmitter.event().name("done").data("done"));
                        emitter.complete();
                        return;
                    }
                    Thread.sleep(POLL.toMillis());
                }
                emitter.complete();
            } catch (IOException | IllegalStateException e) {
                // 前端關閉連線
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                emitter.complete();
            }
        });
        return emitter;
    }

    private Map<String, Object> view(UUID runId) {
        QueryRunStore.Run run = runs.get(runId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到查詢：" + runId));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("run", run);
        out.put("outcome", run.outcomeJson() == null ? null : json.readTree(run.outcomeJson()));
        out.put("steps", runs.steps(runId).stream().map(s -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("ordinal", s.ordinal());
            m.put("action", s.action());
            m.put("label", s.label());
            m.put("status", s.status());
            m.put("detail", json.readTree(s.detailJson()));
            m.put("startedAt", s.startedAt());
            m.put("finishedAt", s.finishedAt());
            return m;
        }).toList());
        return out;
    }
}
