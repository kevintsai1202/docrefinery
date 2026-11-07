package io.docrefinery.api.config;

import io.docrefinery.api.project.ProjectService;
import io.docrefinery.api.settings.RuntimeSettings;
import io.docrefinery.api.web.DataQueryController;
import io.docrefinery.mcp.DocrefineryTools;
import io.docrefinery.mcp.McpEnvironment;
import io.docrefinery.pipeline.search.DocumentSearchService;
import io.docrefinery.pipeline.search.SearchOptions;
import io.docrefinery.pipeline.search.TieredSearch;
import io.docrefinery.pipeline.table.query.TableDataService;
import io.docrefinery.storage.table.TableFactStore;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * M4 MCP 工具的組裝：工具（docrefinery-mcp）呼叫 pipeline 服務，執行環境（租戶、專案、設定頁門檻）由這裡提供。
 * MCP 伺服器本身由 spring-ai-starter-mcp-server-webmvc 自動組裝（端點 /mcp，Streamable HTTP），掃描 @McpTool。
 */
@Configuration
public class McpConfig {

    @Bean
    McpEnvironment mcpEnvironment(ProjectService projects, RuntimeSettings settings, DocrefineryProperties props) {
        return new McpEnvironment() {
            @Override
            public String tenant() {
                return props.tenant();
            }

            @Override
            public List<Map<String, Object>> projects() {
                return projects.list().stream().map(p -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", p.id().toString());
                    m.put("name", p.name());
                    m.put("domain", p.domain());
                    return m;
                }).toList();
            }

            @Override
            public boolean projectExists(UUID projectId) {
                return projects.exists(projectId);
            }

            @Override
            public TableDataService.ResolveOptions resolveOptions(UUID projectId) {
                return DataQueryController.resolveOptions(settings, projectId);
            }

            @Override
            public SearchOptions searchOptions(UUID projectId) {
                return settings.searchOptions(projectId);
            }
        };
    }

    /** MCP 工具；沒有向量模型時段落檢索工具會回報無法使用，其他工具照常。 */
    @Bean
    DocrefineryTools docrefineryTools(TableDataService data, ObjectProvider<TieredSearch> search, TableFactStore tables,
                                      McpEnvironment env) {
        TieredSearch s = search.getIfAvailable();
        return new DocrefineryTools(data, s == null ? null : new DocumentSearchService(s, tables), env);
    }
}
