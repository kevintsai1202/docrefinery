package io.docrefinery.api.web;

import io.docrefinery.api.config.DocrefineryProperties;
import io.docrefinery.api.project.ProjectService;
import io.docrefinery.pipeline.search.TieredResult;
import io.docrefinery.pipeline.search.TieredSearch;
import io.docrefinery.storage.chunk.ChunkHit;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * 多層檢索 API：專案＋議題 → 專案 → 全庫，結果不足才擴大；每筆標示來自哪一層、是否來自其他專案。
 */
@RestController
@RequestMapping("/api/v1/search")
public class SearchController {

    /** 單次最多回傳筆數。 */
    private static final int MAX_K = 50;

    /** 沒有向量模型（VOYAGE_API_KEY）時不存在。 */
    private final ObjectProvider<TieredSearch> search;
    private final ProjectService projects;
    private final DocrefineryProperties props;
    /** 執行期設定（檢索門檻、重排等依專案取值）。 */
    private final io.docrefinery.api.settings.RuntimeSettings settings;

    /** 表格切塊對應的資料表。 */
    private final io.docrefinery.storage.table.TableFactStore tableStore;

    public SearchController(ObjectProvider<TieredSearch> search, ProjectService projects, DocrefineryProperties props,
            io.docrefinery.api.settings.RuntimeSettings settings, io.docrefinery.storage.table.TableFactStore tableStore) {
        this.tableStore = tableStore;
        this.search = search;
        this.projects = projects;
        this.props = props;
        this.settings = settings;
    }

    /**
     * 一筆檢索結果（含溯源）。
     *
     * @param tier         來自哪一層：PROJECT_TOPICS／PROJECT／TENANT
     * @param otherProject 來自查詢專案以外的專案（全庫擴大時）
     * @param vectorScore  向量相似度；只命中關鍵字時為 null
     * @param relevance    Jev 相關機率；未重排為 null
     * @param tables       表格切塊對應的資料表（數值請以 dataQuery 指示的表格資料查詢取得，不要從 content 讀數字）
     * @param dataQuery    表格切塊時的查詢指引；其他切塊為 null
     */
    public record Hit(String tier, UUID documentId, UUID projectId, boolean otherProject, String sourceName,
            int pageFrom, int pageTo, List<String> headingPath, List<String> blockIds, String kind, String content,
            boolean vectorHit, boolean keywordHit, Double vectorScore, Double relevance,
            List<io.docrefinery.storage.table.TableView> tables, String dataQuery) {
    }

    /**
     * 檢索。
     *
     * @param q         查詢文字
     * @param projectId 專案；不帶則只查全庫
     * @param topics    議題（可多個）；須搭配專案
     * @param k         筆數（預設 10，最多 50）
     */
    @GetMapping
    public List<Hit> search(@RequestParam("q") String q,
            @RequestParam(value = "projectId", required = false) UUID projectId,
            @RequestParam(value = "topics", required = false) List<String> topics,
            @RequestParam(value = "k", defaultValue = "10") int k) {
        if (q == null || q.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "查詢文字不可空白");
        }
        TieredSearch s = search.getIfAvailable();
        if (s == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "未設定向量模型（.env 的 VOYAGE_API_KEY），無法檢索");
        }
        List<String> t = topics == null ? List.of() : topics.stream().map(String::strip).filter(x -> !x.isEmpty()).toList();
        if (!t.isEmpty() && projectId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "依議題篩選須指定 projectId");
        }
        if (projectId != null && !projects.exists(projectId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到專案：" + projectId);
        }
        int size = Math.max(1, Math.min(MAX_K, k));
        return s.search(props.tenant(), q, projectId, t, size, settings.searchOptions(projectId)).stream()
                .map(r -> hit(r, projectId)).toList();
    }

    private Hit hit(TieredResult r, UUID queryProject) {
        ChunkHit h = r.result().hit();
        boolean other = queryProject != null && h.projectId() != null && !queryProject.equals(h.projectId());
        List<io.docrefinery.storage.table.TableView> tables = List.of();
        String dataQuery = null;
        if ("TABLE".equals(h.kind()) && h.documentId() != null) {
            // 表格切塊：附上對應的資料表，數值改走表格資料查詢（不從向量文字回答數字）
            tables = tableStore.tablesForBlocks(h.documentId(), h.pageFrom(), h.pageTo(), h.blockIds());
            dataQuery = tables.isEmpty() ? "此表格尚未入庫，數值請以原文為準並核對來源頁"
                    : "數值請以 POST /api/v1/projects/" + h.projectId() + "/data/query 查詢，條件 documentIds=["
                    + h.documentId() + "]；可先以 data/indicators/resolve 選定指標";
        }
        return new Hit(r.tier().name(), h.documentId(), h.projectId(), other, h.sourceName(), h.pageFrom(), h.pageTo(),
                h.headingPath(), h.blockIds(), h.kind(), h.content(), r.result().vectorHit(), r.result().keywordHit(),
                r.result().vectorHit() ? h.score() : null, r.relevance(), tables, dataQuery);
    }
}
