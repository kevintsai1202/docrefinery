package io.docrefinery.api.graph;

import io.docrefinery.pipeline.table.query.TableDataService;
import io.docrefinery.storage.chunk.ChunkDigestStore;
import io.docrefinery.storage.graph.GraphStore;
import io.docrefinery.storage.table.FactQueryStore;
import io.docrefinery.storage.table.TableFactStore;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 輕量 GraphRAG 的服務（RAG 階段 5）：資料變動時重建圖（不呼叫 LLM）、給圖形化頁面的節點與邊、節點內容
 * （文件摘要、表格重點、指標各年數值）、依選取的地區×指標×年度查表格事實。
 */
public class GraphService {

    private static final Logger log = LoggerFactory.getLogger(GraphService.class);
    /** 圖形化頁面預設顯示的節點種類（TABLE 太多，點選展開）。 */
    public static final List<String> DEFAULT_KINDS = List.of("DOCUMENT", "CATEGORY", "TOPIC", "INDICATOR", "REGION",
            "PERIOD");

    private final GraphStore graph;
    private final ChunkDigestStore digests;
    private final TableFactStore tables;
    /** 可為 null（沒有表格查詢服務時不提供數值）。 */
    private final TableDataService tableData;
    private final JdbcClient jdbc;
    private final Clock clock;

    public GraphService(GraphStore graph, ChunkDigestStore digests, TableFactStore tables, TableDataService tableData,
                        JdbcClient jdbc, Clock clock) {
        this.graph = graph;
        this.digests = digests;
        this.tables = tables;
        this.tableData = tableData;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** 重建一個資料有變動的專案（排程每輪呼叫）；有重建回 true。 */
    public boolean rebuildStale() {
        for (UUID p : graph.projects()) {
            String fp = graph.fingerprint(p);
            if (!graph.builtFingerprint(p).map(fp::equals).orElse(false)) {
                GraphStore.Build b = graph.rebuild(p, fp, clock.instant());
                log.info("圖譜重建 project={} nodes={} edges={}", p, b.nodes(), b.edges());
                return true;
            }
        }
        return false;
    }

    /** 立即重建。 */
    public GraphStore.Build rebuild(UUID projectId) {
        return graph.rebuild(projectId, graph.fingerprint(projectId), clock.instant());
    }

    /** 圖形化頁面的資料。 */
    public record View(Map<String, Object> build, List<GraphStore.Node> nodes, List<GraphStore.Edge> edges) {
    }

    /**
     * 圖形化頁面的資料：每種節點各取連線最多的前幾個（總數上限平均分配；指標常有數千個，不分配會佔滿整張圖），
     * 加上額外指定的節點（搜尋後加入的）。
     */
    public View view(UUID projectId, List<String> kinds, int limit, List<UUID> include) {
        List<String> ks = kinds == null || kinds.isEmpty() ? DEFAULT_KINDS : kinds;
        int perKind = Math.max(5, Math.min(limit, 1000) / ks.size());
        List<GraphStore.Node> nodes = new ArrayList<>();
        for (String k : ks) {
            nodes.addAll(graph.nodes(projectId, List.of(k), perKind));
        }
        if (include != null) {
            java.util.Set<UUID> have = new java.util.HashSet<>(nodes.stream().map(GraphStore.Node::id).toList());
            include.stream().filter(id -> !have.contains(id)).map(graph::node).flatMap(Optional::stream)
                    .forEach(nodes::add);
        }
        List<UUID> ids = nodes.stream().map(GraphStore.Node::id).toList();
        List<GraphStore.Edge> edges = new ArrayList<>(graph.edgesAmong(ids));
        if (!ks.contains("TABLE")) {
            // 表格節點沒顯示：文件→表格→X 併成文件→X
            edges.addAll(graph.collapsedEdges(ids));
        }
        // 同一對節點同一種連線只留一條（文件→地區可能同時來自文件資訊與表格）
        Map<String, GraphStore.Edge> unique = new LinkedHashMap<>();
        edges.forEach(e -> unique.merge(e.src() + "|" + e.dst() + "|" + e.kind(), e,
                (a, b) -> new GraphStore.Edge(a.src(), a.dst(), a.kind(), a.weight() + b.weight())));
        edges = new ArrayList<>(unique.values());
        return new View(graph.buildInfo(projectId).orElse(Map.of()), nodes, edges);
    }

    /** 依名稱搜尋節點。 */
    public List<GraphStore.Node> search(UUID projectId, String q) {
        return q == null || q.isBlank() ? List.of() : graph.search(projectId, q.strip(), 30);
    }

    /** 節點明細：節點、鄰居、內容。 */
    public record Detail(GraphStore.Node node, List<GraphStore.Neighbor> neighbors, Map<String, Object> content) {
    }

    public Optional<Detail> detail(UUID nodeId) {
        return graph.node(nodeId).map(n -> new Detail(n, graph.neighbors(nodeId, 60), content(n)));
    }

    /** 依種類取內容：文件摘要、表格重點、指標各年數值；其他種類看鄰居即可。 */
    private Map<String, Object> content(GraphStore.Node n) {
        Map<String, Object> out = new LinkedHashMap<>();
        switch (n.kind()) {
            case "DOCUMENT" -> parsedIdOf(UUID.fromString(n.key())).ifPresent(pid -> digests.list(pid).stream()
                    .filter(g -> ChunkDigestStore.DOCUMENT.equals(g.level())).findFirst()
                    .ifPresent(g -> out.put("digest", g.content())));
            case "TABLE" -> tables.summary(UUID.fromString(n.key())).ifPresent(s -> out.put("summary", s));
            case "INDICATOR" -> {
                if (tableData != null) {
                    UUID projectId = projectOf(n.id());
                    out.put("facts", facts(projectId, List.of(), List.of(n.key()), List.of()));
                }
            }
            default -> {
            }
        }
        return out;
    }

    /** 一筆事實（頁面表格用）。 */
    public record FactRow(String indicator, String period, String region, String label, String value, String unit,
                          String sourceName, int pageNo, UUID documentId) {
    }

    /**
     * 依圖上選取的地區、指標、年度查表格事實（沿用表格資料查詢）。年度不連續時查範圍後再篩。
     *
     * @param regions    地區值（空＝不限；「(無)」＝全國）
     * @param indicators 指標（空＝不限，但至少要選地區或年度之一）
     * @param years      西元年（空＝不限）
     */
    public List<FactRow> facts(UUID projectId, List<String> regions, List<String> indicators, List<String> years) {
        if (tableData == null) {
            return List.of();
        }
        List<String> ys = years == null ? List.of() : years.stream().sorted().toList();
        Map<String, List<String>> dims = regions == null || regions.isEmpty() ? null : Map.of("region", regions);
        var result = tableData.query(projectId, new TableDataService.Query(null, dims,
                ys.isEmpty() ? null : ys.getFirst(), ys.isEmpty() ? null : ys.getLast(), null, true, null, null, null,
                null, 500, indicators == null || indicators.isEmpty() ? null : indicators));
        List<FactRow> out = new ArrayList<>();
        for (FactQueryStore.FactHit f : result.facts() == null ? List.<FactQueryStore.FactHit>of() : result.facts()) {
            if (!ys.isEmpty() && (f.period() == null || !ys.contains(f.period().substring(0, Math.min(4,
                    f.period().length()))))) {
                continue;
            }
            List<String> labels = new ArrayList<>(f.rowLabels());
            labels.addAll(f.colLabels());
            out.add(new FactRow(f.indicator(), f.period(), f.dimensions() == null ? null : f.dimensions().get("region"),
                    String.join(" > ", labels), f.value() == null ? f.raw() : f.value().toPlainString(), f.unit(),
                    f.sourceName(), f.pageNo(), f.documentId()));
        }
        out.sort(java.util.Comparator.comparing((FactRow r) -> r.period() == null ? "" : r.period())
                .thenComparing(r -> r.region() == null ? "" : r.region()));
        return out;
    }

    private Optional<UUID> parsedIdOf(UUID documentId) {
        return jdbc.sql("""
                SELECT t.document_id FROM document d JOIN parse_task t ON t.id = d.task_id WHERE d.id = ?
                """).param(documentId).query(UUID.class).optional();
    }

    private UUID projectOf(UUID nodeId) {
        return jdbc.sql("SELECT project_id FROM graph_node WHERE id = ?").param(nodeId).query(UUID.class).single();
    }
}
