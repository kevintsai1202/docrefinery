package io.docrefinery.api.web;

import io.docrefinery.api.project.ProjectService;
import io.docrefinery.api.settings.RuntimeSettings;
import io.docrefinery.pipeline.table.query.IndicatorResolver;
import io.docrefinery.pipeline.table.query.TableDataService;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * 表格資料查詢 API（讓 AI 與程式自行取得數據）。邏輯在 pipeline 的 {@link TableDataService}，
 * 與 MCP 工具共用：
 * <ul>
 *   <li>{@code GET .../data/catalog}：能查什麼——表格種類、常見指標、維度與實際出現的值；</li>
 *   <li>{@code POST .../data/indicators/resolve}：指標選擇（Jev 打分，達門檻且領先才自動採用）；</li>
 *   <li>{@code POST .../data/query}：依種類、維度值、期間、指標篩選；給 groupBy 時回傳彙總；</li>
 *   <li>{@code GET .../data/facts/{factId}/source}：單一數值的來源。</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/projects/{id}/data")
public class DataQueryController {

    private final TableDataService data;
    private final ProjectService projects;
    private final RuntimeSettings settings;

    public DataQueryController(TableDataService data, ProjectService projects, RuntimeSettings settings) {
        this.data = data;
        this.projects = projects;
        this.settings = settings;
    }

    /**
     * 指標解析輸入。
     *
     * @param question 使用者的問題
     * @param category 限定表格種類（可為 null）
     */
    public record ResolveRequest(String question, String category) {
    }

    @GetMapping("/catalog")
    public Map<String, Object> catalog(@PathVariable UUID id) {
        require(id);
        return data.catalog(id);
    }

    @PostMapping("/query")
    public TableDataService.Result query(@PathVariable UUID id, @RequestBody TableDataService.Query r) {
        require(id);
        return data.query(id, r);
    }

    @PostMapping("/indicators/resolve")
    public IndicatorResolver.Resolution resolve(@PathVariable UUID id, @RequestBody ResolveRequest r) {
        require(id);
        return data.resolve(id, r.question(), r.category(), resolveOptions(settings, id));
    }

    @GetMapping("/facts/{factId}/source")
    public Map<String, Object> source(@PathVariable UUID id, @PathVariable long factId) {
        Map<String, Object> s = data.source(id, factId);
        if (s == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到資料：" + factId);
        }
        return s;
    }

    /** 指標選擇參數（設定頁，依專案）。 */
    public static TableDataService.ResolveOptions resolveOptions(RuntimeSettings settings, UUID projectId) {
        return new TableDataService.ResolveOptions(settings.getInt("query.indicator-candidates", projectId),
                settings.getDouble("query.indicator-auto-threshold", projectId),
                settings.getDouble("query.indicator-margin", projectId));
    }

    /** 條件不合法（維度代碼、彙總方式、問題空白）：400。 */
    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<ProblemDetail> invalid(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage()));
    }

    private void require(UUID id) {
        if (!projects.exists(id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到專案：" + id);
        }
    }
}
