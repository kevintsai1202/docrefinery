package io.docrefinery.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.docrefinery.pipeline.search.SearchOptions;
import io.docrefinery.pipeline.table.query.TableDataService;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.ai.mcp.annotation.McpTool;

/**
 * MCP 工具：工具清單與名稱固定（外部 AI 依名稱呼叫）、專案 id 驗證、沒有向量模型時段落檢索回報無法使用。
 */
class DocrefineryToolsTest {

    private final UUID known = UUID.randomUUID();

    private final McpEnvironment env = new McpEnvironment() {
        @Override
        public String tenant() {
            return "default";
        }

        @Override
        public List<Map<String, Object>> projects() {
            return List.of(Map.of("id", known.toString(), "name", "統計"));
        }

        @Override
        public boolean projectExists(UUID projectId) {
            return known.equals(projectId);
        }

        @Override
        public TableDataService.ResolveOptions resolveOptions(UUID projectId) {
            return new TableDataService.ResolveOptions(20, 0.8, 0.2);
        }

        @Override
        public SearchOptions searchOptions(UUID projectId) {
            return new SearchOptions(5, 0.35, false, 20);
        }
    };

    private final DocrefineryTools tools = new DocrefineryTools(null, null, env);

    @Test
    void toolNamesAreStable() {
        List<String> names = Arrays.stream(DocrefineryTools.class.getMethods())
                .map(m -> m.getAnnotation(McpTool.class)).filter(a -> a != null).map(McpTool::name).sorted().toList();

        assertThat(names).containsExactly("get_fact_source", "list_project_catalog", "list_projects",
                "query_table_facts", "resolve_indicators", "search_document_chunks");
        for (Method m : DocrefineryTools.class.getMethods()) {
            McpTool a = m.getAnnotation(McpTool.class);
            if (a != null) {
                assertThat(a.description()).as(a.name()).isNotBlank();
            }
        }
    }

    @Test
    void listProjectsAndValidateProjectId() {
        assertThat(tools.listProjects()).hasSize(1);
        assertThatThrownBy(() -> tools.catalog("not-a-uuid")).hasMessageContaining("格式不正確");
        assertThatThrownBy(() -> tools.catalog(UUID.randomUUID().toString())).hasMessageContaining("找不到專案");
    }

    @Test
    void searchWithoutEmbedderExplains() {
        assertThatThrownBy(() -> tools.searchChunks("長照", known.toString(), null, null))
                .hasMessageContaining("未設定向量模型");
    }
}
