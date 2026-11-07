package io.docrefinery.mcp;

import io.docrefinery.pipeline.search.SearchOptions;
import io.docrefinery.pipeline.table.query.TableDataService;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * MCP 工具需要的執行環境（由 api 實作）：租戶、專案清單、設定頁的門檻。讓 mcp 模組不必相依 api。
 */
public interface McpEnvironment {

    /** 目前租戶。 */
    String tenant();

    /** 專案清單：id、name、domain。 */
    List<Map<String, Object>> projects();

    /** 專案是否存在（同租戶）。 */
    boolean projectExists(UUID projectId);

    /** 指標選擇參數（設定頁，依專案）。 */
    TableDataService.ResolveOptions resolveOptions(UUID projectId);

    /** 檢索參數（設定頁，依專案）。 */
    SearchOptions searchOptions(UUID projectId);
}
