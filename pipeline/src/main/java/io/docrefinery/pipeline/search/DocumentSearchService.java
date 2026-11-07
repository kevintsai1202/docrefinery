package io.docrefinery.pipeline.search;

import io.docrefinery.storage.chunk.ChunkHit;
import io.docrefinery.storage.table.TableFactStore;
import io.docrefinery.storage.table.TableView;
import java.util.List;
import java.util.UUID;

/**
 * 文件段落檢索服務（P4-1）：多層檢索（專案＋議題 → 專案 → 全庫）的結果，表格切塊再附上對應的資料表與查詢指引
 * （數字改走表格資料查詢，不從向量文字回答）。REST 的 SearchController 與 MCP 工具共用。
 */
public class DocumentSearchService {

    /**
     * 一筆檢索結果（含溯源）。
     *
     * @param tier         來自哪一層：PROJECT_TOPICS／PROJECT／TENANT
     * @param otherProject 來自查詢專案以外的專案（全庫擴大時）
     * @param vectorScore  向量相似度；只命中關鍵字時為 null
     * @param relevance    Jev 相關機率；未重排為 null
     * @param tables       表格切塊對應的資料表
     * @param dataQuery    表格切塊時的查詢指引；其他切塊為 null
     */
    public record Hit(String tier, UUID documentId, UUID projectId, boolean otherProject, String sourceName,
                      int pageFrom, int pageTo, List<String> headingPath, List<String> blockIds, String kind,
                      String content, boolean vectorHit, boolean keywordHit, Double vectorScore, Double relevance,
                      List<TableView> tables, String dataQuery) {
    }

    private final TieredSearch search;
    private final TableFactStore tables;

    public DocumentSearchService(TieredSearch search, TableFactStore tables) {
        this.search = search;
        this.tables = tables;
    }

    /**
     * 檢索。
     *
     * @param projectId 專案；null 只查全庫
     * @param topics    議題（須搭配專案）
     * @param k         筆數
     * @param options   檢索門檻等（設定頁，依專案）
     */
    public List<Hit> search(String tenantId, String query, UUID projectId, List<String> topics, int k,
                            SearchOptions options) {
        return search.search(tenantId, query, projectId, topics, k, options).stream()
                .map(r -> hit(r, projectId)).toList();
    }

    private Hit hit(TieredResult r, UUID queryProject) {
        ChunkHit h = r.result().hit();
        boolean other = queryProject != null && h.projectId() != null && !queryProject.equals(h.projectId());
        List<TableView> found = List.of();
        String dataQuery = null;
        if ("TABLE".equals(h.kind()) && h.documentId() != null) {
            found = tables.tablesForBlocks(h.documentId(), h.pageFrom(), h.pageTo(), h.blockIds());
            dataQuery = found.isEmpty() ? "此表格尚未入庫，數值請以原文為準並核對來源頁"
                    : "數值請以表格資料查詢取得（專案 " + h.projectId() + "，documentIds=[" + h.documentId()
                    + "]）；可先以指標選擇選定指標";
        }
        return new Hit(r.tier().name(), h.documentId(), h.projectId(), other, h.sourceName(), h.pageFrom(),
                h.pageTo(), h.headingPath(), h.blockIds(), h.kind(), h.content(), r.result().vectorHit(),
                r.result().keywordHit(), r.result().vectorHit() ? h.score() : null, r.relevance(), found, dataQuery);
    }
}
