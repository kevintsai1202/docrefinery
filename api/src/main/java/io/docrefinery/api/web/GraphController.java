package io.docrefinery.api.web;

import io.docrefinery.api.graph.GraphService;
import io.docrefinery.storage.graph.GraphStore;
import java.util.Arrays;
import java.util.List;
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
 * 輕量 GraphRAG 的 API：專案的圖（節點與邊）、節點明細（鄰居與內容）、依選取節點查表格事實、立即重建。
 */
@RestController
@RequestMapping("/api/v1")
public class GraphController {

    private final GraphService graph;

    public GraphController(GraphService graph) {
        this.graph = graph;
    }

    /**
     * 專案的圖。
     *
     * @param kinds 節點種類（逗號分隔；預設不含 TABLE）
     * @param limit 節點上限（依連線數多到少）
     */
    @GetMapping("/projects/{id}/graph")
    public GraphService.View view(@PathVariable UUID id, @RequestParam(value = "kinds", required = false) String kinds,
                                  @RequestParam(value = "limit", defaultValue = "300") int limit,
                                  @RequestParam(value = "include", required = false) List<UUID> include) {
        List<String> k = kinds == null || kinds.isBlank() ? List.of()
                : Arrays.stream(kinds.split(",")).map(String::strip).filter(s -> !s.isEmpty()).toList();
        return graph.view(id, k, limit, include);
    }

    /** 依名稱搜尋節點。 */
    @GetMapping("/projects/{id}/graph/search")
    public List<GraphStore.Node> search(@PathVariable UUID id, @RequestParam("q") String q) {
        return graph.search(id, q);
    }

    /** 立即重建專案的圖。 */
    @PostMapping("/projects/{id}/graph/rebuild")
    public GraphStore.Build rebuild(@PathVariable UUID id) {
        return graph.rebuild(id);
    }

    /** 節點明細。 */
    @GetMapping("/graph/nodes/{nodeId}")
    public GraphService.Detail node(@PathVariable UUID nodeId) {
        return graph.detail(nodeId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到節點：" + nodeId));
    }

    /** 選取的地區、指標、年度。 */
    public record Selection(List<String> regions, List<String> indicators, List<String> years) {
    }

    /** 依圖上選取的節點查表格事實（地區、指標、年度至少選一種）。 */
    @PostMapping("/projects/{id}/graph/facts")
    public List<GraphService.FactRow> facts(@PathVariable UUID id, @RequestBody Selection s) {
        boolean any = s != null && ((s.regions() != null && !s.regions().isEmpty())
                || (s.indicators() != null && !s.indicators().isEmpty()) || (s.years() != null && !s.years().isEmpty()));
        if (!any) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "請至少選一個地區、指標或年度");
        }
        return graph.facts(id, s.regions(), s.indicators(), s.years());
    }
}
