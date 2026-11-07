package io.docrefinery.mcp;

import io.docrefinery.pipeline.search.DocumentSearchService;
import io.docrefinery.pipeline.table.query.IndicatorResolver;
import io.docrefinery.pipeline.table.query.TableDataService;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;

/**
 * Docrefinery 的 MCP 工具（M4）：讓外部 AI 自行查詢文件與統計數據。建議的使用順序：
 * <ol>
 *   <li>{@code list_projects} 取得專案；</li>
 *   <li>{@code list_project_catalog} 看能查什麼（表格種類、維度與值、常見指標、期間範圍）；</li>
 *   <li>{@code resolve_indicators} 把問題對到標準指標（分數接近時請先問使用者）；</li>
 *   <li>{@code query_table_facts} 以結構化條件查數據（不接受 SQL）；</li>
 *   <li>{@code get_fact_source} 取得引用來源（報告、頁碼、表名、原始儲存格）；</li>
 *   <li>{@code search_document_chunks} 查文字段落（數字以 query_table_facts 為準）。</li>
 * </ol>
 * 工具只呼叫 pipeline 的服務，與 REST API 結果一致。
 */
public class DocrefineryTools {

    /** 檢索筆數上限。 */
    private static final int MAX_K = 50;

    private final TableDataService data;
    /** 沒有向量模型時為 null（search_document_chunks 回傳說明）。 */
    private final DocumentSearchService search;
    private final McpEnvironment env;

    public DocrefineryTools(TableDataService data, DocumentSearchService search, McpEnvironment env) {
        this.data = data;
        this.search = search;
        this.env = env;
    }

    @McpTool(name = "list_projects", description = "列出可查詢的專案（id、名稱、領域）。其他工具都需要專案 id。")
    public List<Map<String, Object>> listProjects() {
        return env.projects();
    }

    @McpTool(name = "list_project_catalog", description = "列出專案能查什麼：表格種類（表格數、事實數、期間範圍、單位）、"
            + "各種類常見指標、維度（縣市、性別、年齡組…）與實際出現的值，以及查詢注意事項。查數據前先呼叫。")
    public Map<String, Object> catalog(@McpToolParam(description = "專案 id（list_projects 取得）") String projectId) {
        return data.catalog(project(projectId));
    }

    @McpTool(name = "resolve_indicators", description = "把使用者的問題對到專案中的標準指標：回傳依分數排序的候選。"
            + "autoSelected=true 時可直接用 chosen 的指標查詢；否則請把前幾個候選列給使用者選，不要自行猜測。")
    public IndicatorResolver.Resolution resolveIndicators(
            @McpToolParam(description = "專案 id") String projectId,
            @McpToolParam(description = "使用者的問題，例如「女性勞動力參與率」") String question,
            @McpToolParam(description = "限定表格種類代碼（catalog 的 categories.category），可省略", required = false)
            String category) {
        UUID id = project(projectId);
        return data.resolve(id, question, blankToNull(category), env.resolveOptions(id));
    }

    @McpTool(name = "query_table_facts", description = "以結構化條件查詢已入庫、通過驗證的統計數據（不接受 SQL）。"
            + "給 groupBy 時回傳合計或平均（一律依指標與標準單位分組，不同指標不會加在一起），否則回傳每一格與來源。"
            + "建議先用 resolve_indicators 選定指標，放在 indicators。")
    public TableDataService.Result queryFacts(
            @McpToolParam(description = "專案 id") String projectId,
            @McpToolParam(description = "表格種類代碼", required = false) String category,
            @McpToolParam(description = "維度條件：維度代碼 → 允許的值，例如 {\"sex\":[\"女\"],\"region\":[\"臺中市\"]}；"
                    + "空清單表示要有此維度", required = false) Map<String, List<String>> dimensions,
            @McpToolParam(description = "期間起，例如 2020 或 2020-05", required = false) String periodFrom,
            @McpToolParam(description = "期間迄", required = false) String periodTo,
            @McpToolParam(description = "指標精確值（resolve_indicators 選定）", required = false) List<String> indicators,
            @McpToolParam(description = "指標或標籤包含的文字（模糊，僅在沒有選定指標時用）", required = false)
            String labelContains,
            @McpToolParam(description = "分組：period、category 或維度代碼", required = false) List<String> groupBy,
            @McpToolParam(description = "SUM（預設）或 AVG", required = false) String aggregate,
            @McpToolParam(description = "是否包含總計、平均等彙總格（預設否）", required = false) Boolean includeTotals,
            @McpToolParam(description = "筆數上限（預設 200，最多 1000）", required = false) Integer limit) {
        return data.query(project(projectId), new TableDataService.Query(blankToNull(category), dimensions,
                blankToNull(periodFrom), blankToNull(periodTo), blankToNull(labelContains), includeTotals, null, null,
                groupBy, blankToNull(aggregate), limit, indicators));
    }

    @McpTool(name = "get_fact_source", description = "取得單一數值的來源：報告名稱、頁碼、表名、列欄標籤、原始儲存格文字、"
            + "版面位置與檢視網址。回答時請附上報告與頁碼。")
    public Map<String, Object> factSource(@McpToolParam(description = "專案 id") String projectId,
                                          @McpToolParam(description = "事實 id（query_table_facts 的 factId）") long factId) {
        Map<String, Object> s = data.source(project(projectId), factId);
        if (s == null) {
            throw new IllegalArgumentException("找不到資料：" + factId);
        }
        return s;
    }

    @McpTool(name = "search_document_chunks", description = "檢索文件段落（向量＋關鍵字混合，先查專案與議題，不足再擴大）。"
            + "命中表格時只回傳表格說明與對應資料表（tables、dataQuery），數字請用 query_table_facts 取得。")
    public List<DocumentSearchService.Hit> searchChunks(
            @McpToolParam(description = "查詢文字") String query,
            @McpToolParam(description = "專案 id（省略則查全庫）", required = false) String projectId,
            @McpToolParam(description = "議題名稱（須搭配專案）", required = false) List<String> topics,
            @McpToolParam(description = "筆數（預設 10，最多 50）", required = false) Integer k) {
        if (search == null) {
            throw new IllegalStateException("未設定向量模型，無法檢索段落");
        }
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("查詢文字不可空白");
        }
        UUID id = projectId == null || projectId.isBlank() ? null : project(projectId);
        List<String> t = topics == null ? List.of() : topics;
        if (!t.isEmpty() && id == null) {
            throw new IllegalArgumentException("依議題篩選須指定專案");
        }
        int size = Math.max(1, Math.min(MAX_K, k == null ? 10 : k));
        return search.search(env.tenant(), query, id, t, size, env.searchOptions(id));
    }

    /** 專案 id 必須存在（同租戶）。 */
    private UUID project(String projectId) {
        UUID id;
        try {
            id = UUID.fromString(projectId == null ? "" : projectId.strip());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("專案 id 格式不正確：" + projectId);
        }
        if (!env.projectExists(id)) {
            throw new IllegalArgumentException("找不到專案：" + projectId);
        }
        return id;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
