package io.docrefinery.api.web;

import io.docrefinery.api.audit.AuditService;
import io.docrefinery.storage.audit.AuditStore;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * 稽核的 API：發現列表（含各狀態數量、上次執行）、跨表數值差異、立即重跑、人工覆核。
 */
@RestController
@RequestMapping("/api/v1")
public class AuditController {

    /** 人工覆核可設定的狀態。 */
    private static final Set<String> REVIEW_STATUSES = Set.of("OPEN", "CONFIRMED", "DISMISSED");

    private final AuditService audit;
    private final AuditStore store;
    private final Clock clock;

    public AuditController(AuditService audit, AuditStore store, Clock clock) {
        this.audit = audit;
        this.store = store;
        this.clock = clock;
    }

    /** 專案的稽核發現（status 不給時全部）。 */
    @GetMapping("/projects/{id}/audit")
    public Map<String, Object> list(@PathVariable UUID id, @RequestParam(value = "status", required = false) String status,
                                    @RequestParam(value = "limit", defaultValue = "500") int limit) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("run", store.runInfo(id).orElse(Map.of()));
        out.put("counts", store.counts(id));
        out.put("findings", store.list(id, status == null || status.isBlank() ? null : status, Math.min(limit, 2000)));
        return out;
    }

    /** 跨表數值差異（資訊性）。 */
    @GetMapping("/projects/{id}/audit/cross-table")
    public List<Map<String, Object>> crossTable(@PathVariable UUID id,
                                                @RequestParam(value = "limit", defaultValue = "200") int limit) {
        return store.crossTable(id, Math.min(limit, 1000));
    }

    /** 立即重跑稽核。 */
    @PostMapping("/projects/{id}/audit/run")
    public AuditService.Result run(@PathVariable UUID id) {
        return audit.run(id);
    }

    /** 人工覆核內容。 */
    public record Review(String status, String note) {
    }

    /** 人工覆核：CONFIRMED（確認是錯誤）、DISMISSED（排除）、OPEN（改回待覆核）。 */
    /**
     * 採用 LLM 的建議修正：把建議值寫回該表格的事實（保留原始文字），發現標為已確認。
     * 只有 LLM 結論是解析錯誤、且有建議值的才能採用。
     */
    @PostMapping("/audit/{findingId}/adopt")
    @SuppressWarnings("unchecked")
    public Map<String, Object> adopt(@PathVariable UUID findingId) {
        AuditStore.Finding f = store.find(findingId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到發現"));
        if (!"PARSE_ERROR".equals(f.llmVerdict()) || f.llmSuggest() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "這筆沒有可採用的建議修正");
        }
        List<Map<String, Object>> cells = tools.jackson.databind.json.JsonMapper.builder().build().readValue(f.llmSuggest(), List.class);
        int n = store.adopt(findingId, cells, clock.instant());
        return Map.of("updated", n);
    }

    @PostMapping("/audit/{findingId}/review")
    public Map<String, Object> review(@PathVariable UUID findingId, @RequestBody Review r) {
        if (r == null || !REVIEW_STATUSES.contains(r.status())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "status 只能是 " + REVIEW_STATUSES);
        }
        if (!store.review(findingId, r.status(), r.note(), clock.instant())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到稽核發現：" + findingId);
        }
        return Map.of("id", findingId, "status", r.status());
    }
}
