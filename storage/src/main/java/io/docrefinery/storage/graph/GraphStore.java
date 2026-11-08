package io.docrefinery.storage.graph;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * 輕量 GraphRAG 的圖（RAG 階段 5）：節點與邊全部由既有資料表以 SQL 建出，不呼叫 LLM。
 * <ul>
 *   <li>節點：DOCUMENT、TABLE、CATEGORY（表格種類）、TOPIC（專案議題）、INDICATOR（指標）、REGION（地區）、PERIOD（年度）。</li>
 *   <li>邊：HAS_TABLE、IN_CATEGORY、MEASURES（權重＝事實筆數）、COVERS_REGION、COVERS_PERIOD、ABOUT_TOPIC（權重＝切塊數）。</li>
 * </ul>
 * 邊只到文件／表格層級；指標×地區×期間的數值在查詢時從 table_fact 取。節點內容（摘要、重點、數值）也即時取，不複製進圖。
 */
@org.springframework.stereotype.Component
public class GraphStore {

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
    };

    private final JdbcClient jdbc;
    private final NamedParameterJdbcTemplate named;
    private final JsonMapper json = JsonMapper.builder().build();

    public GraphStore(JdbcClient jdbc, NamedParameterJdbcTemplate named) {
        this.jdbc = jdbc;
        this.named = named;
    }

    /** 節點。 */
    public record Node(UUID id, String kind, String key, String label, Map<String, Object> props) {
    }

    /** 邊。 */
    public record Edge(UUID src, UUID dst, String kind, double weight) {
    }

    /** 建圖結果。 */
    public record Build(int nodes, int edges) {
    }

    /**
     * 專案資料的指紋：文件、表格、事實、對齊、議題歸類有變動時改變（便宜的彙總，不掃事實內容）。
     */
    public String fingerprint(UUID projectId) {
        return jdbc.sql("""
                SELECT concat_ws('|',
                  (SELECT count(*) FROM document d WHERE d.project_id = :p),
                  (SELECT count(*) || ':' || coalesce(sum(t.fact_count), 0) || ':' || coalesce(max(t.created_at)::text, '')
                     FROM doc_table t JOIN document d ON d.id = t.document_id WHERE d.project_id = :p),
                  (SELECT count(*) FROM document d WHERE d.project_id = :p AND d.align_status = 'ALIGNED'),
                  (SELECT count(*) || ':' || coalesce(max(m.updated_at)::text, '')
                     FROM document_metadata m JOIN document d ON d.id = m.document_id WHERE d.project_id = :p),
                  (SELECT count(*) FROM chunk_topic ct JOIN document d ON d.id = ct.document_id WHERE d.project_id = :p),
                  (SELECT count(*) FROM project_topic pt WHERE pt.project_id = :p),
                  (SELECT count(*) FROM project_table_category c WHERE c.project_id = :p))
                """).param("p", projectId).query(String.class).single();
    }

    /** 上次建圖的指紋；沒建過為 empty。 */
    public Optional<String> builtFingerprint(UUID projectId) {
        return jdbc.sql("SELECT fingerprint FROM graph_build WHERE project_id = ?").param(projectId)
                .query(String.class).optional();
    }

    /** 所有專案 id（排程檢查指紋用）。 */
    public List<UUID> projects() {
        return jdbc.sql("SELECT id FROM project ORDER BY created_at").query(UUID.class).list();
    }

    /**
     * 重建專案的圖（同一交易內刪除後重建）。
     *
     * @param fingerprint 建圖時的資料指紋
     */
    @Transactional
    public Build rebuild(UUID projectId, String fingerprint, Instant now) {
        MapSqlParameterSource p = new MapSqlParameterSource("p", projectId);
        named.update("DELETE FROM graph_node WHERE project_id = :p", p);
        // ---------- 節點 ----------
        named.update("""
                INSERT INTO graph_node (id, project_id, kind, key, label, props)
                SELECT gen_random_uuid(), d.project_id, 'DOCUMENT', d.id::text, d.source_name,
                       jsonb_strip_nulls(jsonb_build_object('documentId', d.id, 'title', m.title, 'publisher', m.publisher,
                           'period', m.period, 'region', m.region))
                FROM document d LEFT JOIN document_metadata m ON m.document_id = d.id
                WHERE d.project_id = :p
                """, p);
        named.update("""
                INSERT INTO graph_node (id, project_id, kind, key, label, props)
                SELECT gen_random_uuid(), d.project_id, 'TABLE', t.id::text, coalesce(nullif(t.title, ''), '（無表名）'),
                       jsonb_build_object('tableId', t.id, 'documentId', d.id, 'pageNo', t.page_no,
                           'facts', t.fact_count, 'needsReview', t.needs_review)
                FROM doc_table t JOIN document d ON d.id = t.document_id
                WHERE d.project_id = :p
                """, p);
        named.update("""
                INSERT INTO graph_node (id, project_id, kind, key, label, props)
                SELECT gen_random_uuid(), :p, 'CATEGORY', c.code, c.name, jsonb_build_object('code', c.code)
                FROM project_table_category c WHERE c.project_id = :p
                """, p);
        named.update("""
                INSERT INTO graph_node (id, project_id, kind, key, label, props)
                SELECT gen_random_uuid(), :p, 'TOPIC', t.name, t.name, '{}'::jsonb
                FROM project_topic t WHERE t.project_id = :p
                """, p);
        named.update("""
                INSERT INTO graph_node (id, project_id, kind, key, label, props)
                SELECT gen_random_uuid(), :p, 'INDICATOR', f.indicator, f.indicator, jsonb_build_object('facts', count(*))
                FROM table_fact f JOIN document d ON d.id = f.document_id
                WHERE d.project_id = :p AND f.indicator IS NOT NULL AND f.indicator <> ''
                GROUP BY f.indicator
                """, p);
        named.update("""
                INSERT INTO graph_node (id, project_id, kind, key, label, props)
                SELECT gen_random_uuid(), :p, 'REGION', r, r, '{}'::jsonb FROM (
                    SELECT f.dimensions ->> 'region' AS r FROM table_fact f JOIN document d ON d.id = f.document_id
                    WHERE d.project_id = :p AND f.dimensions ->> 'region' IS NOT NULL
                    UNION SELECT m.region FROM document_metadata m JOIN document d ON d.id = m.document_id
                    WHERE d.project_id = :p AND m.region IS NOT NULL) x
                """, p);
        named.update("""
                INSERT INTO graph_node (id, project_id, kind, key, label, props)
                SELECT gen_random_uuid(), :p, 'PERIOD', y, y || ' 年', jsonb_build_object('roc', y::int - 1911) FROM (
                    SELECT left(f.period, 4) AS y FROM table_fact f JOIN document d ON d.id = f.document_id
                    WHERE d.project_id = :p AND f.period ~ '^[0-9]{4}'
                    UNION SELECT left(m.period, 4) FROM document_metadata m JOIN document d ON d.id = m.document_id
                    WHERE d.project_id = :p AND m.period ~ '^[0-9]{4}') x
                """, p);
        // ---------- 邊 ----------
        edge(p, "HAS_TABLE", """
                SELECT 'DOCUMENT', d.id::text, 'TABLE', t.id::text, 1
                FROM doc_table t JOIN document d ON d.id = t.document_id WHERE d.project_id = :p
                """);
        edge(p, "IN_CATEGORY", """
                SELECT 'TABLE', t.id::text, 'CATEGORY', t.category_code, 1
                FROM doc_table t JOIN document d ON d.id = t.document_id
                WHERE d.project_id = :p AND t.category_code IS NOT NULL
                """);
        edge(p, "MEASURES", """
                SELECT 'TABLE', f.table_id::text, 'INDICATOR', f.indicator, count(*)
                FROM table_fact f JOIN document d ON d.id = f.document_id
                WHERE d.project_id = :p AND f.indicator IS NOT NULL AND f.indicator <> '' GROUP BY 2, 4
                """);
        edge(p, "COVERS_REGION", """
                SELECT 'TABLE', f.table_id::text, 'REGION', f.dimensions ->> 'region', count(*)
                FROM table_fact f JOIN document d ON d.id = f.document_id
                WHERE d.project_id = :p AND f.dimensions ->> 'region' IS NOT NULL GROUP BY 2, 4
                UNION ALL
                SELECT 'DOCUMENT', d.id::text, 'REGION', m.region, 1
                FROM document_metadata m JOIN document d ON d.id = m.document_id
                WHERE d.project_id = :p AND m.region IS NOT NULL
                """);
        edge(p, "COVERS_PERIOD", """
                SELECT 'TABLE', f.table_id::text, 'PERIOD', left(f.period, 4), count(*)
                FROM table_fact f JOIN document d ON d.id = f.document_id
                WHERE d.project_id = :p AND f.period ~ '^[0-9]{4}' GROUP BY 2, 4
                UNION ALL
                SELECT 'DOCUMENT', d.id::text, 'PERIOD', left(m.period, 4), 1
                FROM document_metadata m JOIN document d ON d.id = m.document_id
                WHERE d.project_id = :p AND m.period ~ '^[0-9]{4}'
                """);
        edge(p, "ABOUT_TOPIC", """
                SELECT 'DOCUMENT', ct.document_id::text, 'TOPIC', ct.topic, count(*)
                FROM chunk_topic ct JOIN document d ON d.id = ct.document_id
                WHERE d.project_id = :p AND ct.topic <> '其他' GROUP BY 2, 4
                """);
        int nodes = named.queryForObject("SELECT count(*) FROM graph_node WHERE project_id = :p", p, Integer.class);
        int edges = named.queryForObject("SELECT count(*) FROM graph_edge WHERE project_id = :p", p, Integer.class);
        named.update("""
                INSERT INTO graph_build (project_id, fingerprint, built_at, nodes, edges)
                VALUES (:p, :f, :now, :n, :e)
                ON CONFLICT (project_id) DO UPDATE SET fingerprint = EXCLUDED.fingerprint, built_at = EXCLUDED.built_at,
                    nodes = EXCLUDED.nodes, edges = EXCLUDED.edges
                """, new MapSqlParameterSource(p.getValues()).addValue("f", fingerprint)
                .addValue("now", Timestamp.from(now)).addValue("n", nodes).addValue("e", edges));
        return new Build(nodes, edges);
    }

    /**
     * 新增一種邊：select 回傳（來源種類, 來源 key, 目的種類, 目的 key, 權重），依 key 對回節點 id。
     */
    private void edge(MapSqlParameterSource p, String kind, String select) {
        named.update("""
                INSERT INTO graph_edge (project_id, src, dst, kind, weight)
                SELECT :p, s.id, t.id, :kind, sum(x.w)
                FROM (%s) AS x(sk, skey, tk, tkey, w)
                JOIN graph_node s ON s.project_id = :p AND s.kind = x.sk AND s.key = x.skey
                JOIN graph_node t ON t.project_id = :p AND t.kind = x.tk AND t.key = x.tkey
                GROUP BY s.id, t.id
                ON CONFLICT (src, dst, kind) DO NOTHING
                """.formatted(select), new MapSqlParameterSource(p.getValues()).addValue("kind", kind));
    }

    /**
     * 專案的圖（給圖形化頁面）：指定種類的節點（依連線數多到少，最多 limit 個）與節點之間的邊。
     */
    public List<Node> nodes(UUID projectId, Collection<String> kinds, int limit) {
        return named.query("""
                SELECT n.id, n.kind, n.key, n.label, n.props::text AS props,
                       (SELECT count(*) FROM graph_edge e WHERE e.src = n.id OR e.dst = n.id) AS degree
                FROM graph_node n WHERE n.project_id = :p AND n.kind IN (:kinds)
                ORDER BY degree DESC, n.label LIMIT :limit
                """, new MapSqlParameterSource("p", projectId).addValue("kinds", kinds).addValue("limit", limit),
                (rs, i) -> node(rs));
    }

    /** 依名稱搜尋節點（不分大小寫，連線多的在前）。 */
    public List<Node> search(UUID projectId, String q, int limit) {
        return named.query("""
                SELECT n.id, n.kind, n.key, n.label, n.props::text AS props FROM graph_node n
                WHERE n.project_id = :p AND n.label ILIKE :q
                ORDER BY (SELECT count(*) FROM graph_edge e WHERE e.src = n.id OR e.dst = n.id) DESC, length(n.label)
                LIMIT :limit
                """, new MapSqlParameterSource("p", projectId).addValue("q", "%" + q.replace("%", "\\%") + "%")
                .addValue("limit", limit), (rs, i) -> node(rs));
    }

    /** 這些節點之間的邊。 */
    public List<Edge> edgesAmong(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return named.query("""
                SELECT src, dst, kind, weight FROM graph_edge WHERE src IN (:ids) AND dst IN (:ids)
                """, new MapSqlParameterSource("ids", ids), (rs, i) -> new Edge(rs.getObject("src", UUID.class),
                rs.getObject("dst", UUID.class), rs.getString("kind"), rs.getDouble("weight")));
    }

    /**
     * 表格節點隱藏時的連線：把「文件→表格→X」併成「文件→X」（權重加總），圖上才看得出文件與指標、地區、年度的關係。
     */
    public List<Edge> collapsedEdges(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return named.query("""
                SELECT h.src, e.dst, e.kind, sum(e.weight) AS weight FROM graph_edge h
                JOIN graph_edge e ON e.src = h.dst
                WHERE h.kind = 'HAS_TABLE' AND h.src IN (:ids) AND e.dst IN (:ids)
                GROUP BY h.src, e.dst, e.kind
                """, new MapSqlParameterSource("ids", ids), (rs, i) -> new Edge(rs.getObject("src", UUID.class),
                rs.getObject("dst", UUID.class), rs.getString("kind"), rs.getDouble("weight")));
    }

    /** 單一節點。 */
    public Optional<Node> node(UUID id) {
        return jdbc.sql("SELECT id, kind, key, label, props::text AS props FROM graph_node WHERE id = ?").param(id)
                .query((rs, i) -> node(rs)).optional();
    }

    /** 依種類與 key 找節點。 */
    public Optional<Node> find(UUID projectId, String kind, String key) {
        return jdbc.sql("""
                SELECT id, kind, key, label, props::text AS props FROM graph_node
                WHERE project_id = ? AND kind = ? AND key = ?
                """).params(projectId, kind, key).query((rs, i) -> node(rs)).optional();
    }

    /** 專案中某種類的全部節點（問題比對用）。 */
    public List<Node> nodesOfKind(UUID projectId, String kind) {
        return jdbc.sql("""
                SELECT id, kind, key, label, props::text AS props FROM graph_node WHERE project_id = ? AND kind = ?
                """).params(projectId, kind).query((rs, i) -> node(rs)).list();
    }

    /**
     * 鄰居（兩個方向），依權重多到少。
     *
     * @return 鄰居節點與連線（邊的方向保留原樣）
     */
    public List<Neighbor> neighbors(UUID id, int limit) {
        return jdbc.sql("""
                SELECT n.id, n.kind, n.key, n.label, n.props::text AS props, e.kind AS ekind, e.weight, e.src = ? AS outgoing
                FROM graph_edge e JOIN graph_node n ON n.id = CASE WHEN e.src = ? THEN e.dst ELSE e.src END
                WHERE e.src = ? OR e.dst = ?
                ORDER BY e.weight DESC, n.label LIMIT ?
                """).params(id, id, id, id, limit).query((rs, i) -> new Neighbor(node(rs), rs.getString("ekind"),
                rs.getDouble("weight"), rs.getBoolean("outgoing"))).list();
    }

    /** 鄰居。 */
    public record Neighbor(Node node, String edgeKind, double weight, boolean outgoing) {
    }

    /**
     * 連到這些節點的文件 id（經表格或直接連線），依連線權重加總多到少；查詢 agent 依地區／年度挑代表文件用。
     */
    public List<UUID> documentsLinkedTo(UUID nodeId, int limit) {
        return jdbc.sql("""
                SELECT (doc.props ->> 'documentId')::uuid AS id, sum(w) AS w FROM (
                    SELECT e.src AS doc_id, e.weight AS w FROM graph_edge e WHERE e.dst = ?
                    UNION ALL
                    SELECT h.src, e.weight FROM graph_edge e JOIN graph_edge h ON h.dst = e.src AND h.kind = 'HAS_TABLE'
                    WHERE e.dst = ?) x
                JOIN graph_node doc ON doc.id = x.doc_id AND doc.kind = 'DOCUMENT'
                GROUP BY 1 ORDER BY 2 DESC LIMIT ?
                """).params(nodeId, nodeId, limit).query((rs, i) -> rs.getObject("id", UUID.class)).list();
    }

    /** 建圖狀態。 */
    public Optional<Map<String, Object>> buildInfo(UUID projectId) {
        return jdbc.sql("SELECT fingerprint, built_at, nodes, edges FROM graph_build WHERE project_id = ?")
                .param(projectId).query((rs, i) -> Map.<String, Object>of("builtAt",
                        rs.getTimestamp("built_at").toInstant().toString(), "nodes", rs.getInt("nodes"), "edges",
                        rs.getInt("edges"))).optional();
    }

    private Node node(java.sql.ResultSet rs) throws java.sql.SQLException {
        String props = rs.getString("props");
        return new Node(rs.getObject("id", UUID.class), rs.getString("kind"), rs.getString("key"), rs.getString("label"),
                props == null ? Map.of() : json.readValue(props, MAP));
    }

    /** 給測試：專案各種類的節點數。 */
    public Map<String, Integer> counts(UUID projectId) {
        Map<String, Integer> out = new java.util.TreeMap<>();
        jdbc.sql("SELECT kind, count(*) AS n FROM graph_node WHERE project_id = ? GROUP BY kind").param(projectId)
                .query((rs, i) -> out.put(rs.getString("kind"), rs.getInt("n"))).list();
        jdbc.sql("SELECT 'edge:' || kind AS kind, count(*) AS n FROM graph_edge WHERE project_id = ? GROUP BY kind")
                .param(projectId).query((rs, i) -> out.put(rs.getString("kind"), rs.getInt("n"))).list();
        return out;
    }
}
