package io.docrefinery.api.web;

import io.docrefinery.api.project.ProjectService;
import io.docrefinery.storage.table.FactCheckStore;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * 抽樣核對 API：抽樣 → 對照原文核對（OK／WRONG／UNSURE，可填正確值）→ 依文件統計正確率。
 * 畫面之後隨前端 React 重構一起做；目前可用 API 或 scripts/fact-check-sample.py 產生核對清單。
 */
@RestController
@RequestMapping("/api/v1/projects/{id}/checks")
public class FactCheckController {

    private static final Set<String> STATUSES = Set.of("OK", "WRONG", "UNSURE", "PENDING");
    private static final int MAX_SAMPLE = 200;

    private final FactCheckStore store;
    private final ProjectService projects;
    private final Clock clock;

    public FactCheckController(FactCheckStore store, ProjectService projects, Clock clock) {
        this.store = store;
        this.projects = projects;
        this.clock = clock;
    }

    /**
     * 抽樣輸入。
     *
     * @param size       筆數（預設 20，最多 200）
     * @param documentId 限定文件
     */
    public record SampleRequest(Integer size, UUID documentId) {
    }

    /**
     * 核對結果。
     *
     * @param status    OK、WRONG、UNSURE
     * @param corrected 正確值（WRONG 時填）
     * @param note      備註
     * @param checker   核對者
     */
    public record CheckRequest(String status, String corrected, String note, String checker) {
    }

    /** 抽樣（只抽尚未抽過的事實），回傳本專案待核對清單。 */
    @PostMapping("/sample")
    public Map<String, Object> sample(@PathVariable UUID id, @RequestBody(required = false) SampleRequest r) {
        require(id);
        int size = Math.max(1, Math.min(MAX_SAMPLE, r == null || r.size() == null ? 20 : r.size()));
        List<UUID> created = store.sample(id, r == null ? null : r.documentId(), size, clock.instant());
        return Map.of("created", created.size(), "pending", list(id, "PENDING"));
    }

    /** 核對紀錄（status 可為 PENDING／OK／WRONG／UNSURE），每筆附檢視網址。 */
    @GetMapping
    public List<Map<String, Object>> list(@PathVariable UUID id, @RequestParam(required = false) String status) {
        require(id);
        return store.list(id, status, 1000).stream().map(m -> {
            Map<String, Object> out = new java.util.LinkedHashMap<>(m);
            out.put("viewerUrl", "/viewer/index.html?doc=" + m.get("document_id") + "#page-" + m.get("page_no"));
            return (Map<String, Object>) out;
        }).toList();
    }

    /** 記錄核對結果。 */
    @PutMapping("/{checkId}")
    public void check(@PathVariable UUID id, @PathVariable UUID checkId, @RequestBody CheckRequest r) {
        require(id);
        String status = r.status() == null ? "" : r.status().toUpperCase();
        if (!STATUSES.contains(status)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "狀態須為 OK、WRONG、UNSURE 或 PENDING");
        }
        if (!store.check(id, checkId, status, r.corrected(), r.note(), r.checker(), clock.instant())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到核對紀錄：" + checkId);
        }
    }

    /** 依文件統計正確率。 */
    @GetMapping("/summary")
    public List<Map<String, Object>> summary(@PathVariable UUID id) {
        require(id);
        return store.summary(id);
    }

    private void require(UUID id) {
        if (!projects.exists(id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到專案：" + id);
        }
    }
}
