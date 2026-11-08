package io.docrefinery.storage.vector;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 向量空間（管理介面 3D 呈現）的存取：專案切塊的向量、降維後的座標、真正的 k 近鄰（pgvector 餘弦距離）。
 * <p>
 * 專案的切塊：專案文件（document）→ 解析任務（parse_task）→ 解析結果的切塊（document_chunk.document_id）。
 */
@Component
public class VectorSpaceStore {

    /** 專案切塊的共用 FROM 子句（c＝切塊、d＝專案文件）。 */
    private static final String PROJECT_CHUNKS = """
            FROM document d JOIN parse_task t ON t.id = d.task_id JOIN document_chunk c ON c.document_id = t.document_id
            WHERE d.project_id = :p""";

    private final JdbcClient jdbc;
    private final NamedParameterJdbcTemplate named;

    public VectorSpaceStore(JdbcClient jdbc, NamedParameterJdbcTemplate named) {
        this.jdbc = jdbc;
        this.named = named;
    }

    /** 一個切塊的向量。 */
    public record Vector(UUID chunkId, float[] values) {
    }

    /** 一個點：座標與切塊資訊。 */
    public record Point(UUID chunkId, UUID documentId, String sourceName, String kind, int pageFrom, String heading,
                        String snippet, float x, float y, float z) {
    }

    /** 近鄰：切塊資訊與相似度（1－餘弦距離）。 */
    public record Neighbor(UUID chunkId, UUID documentId, String sourceName, String kind, int pageFrom, String heading,
                           String snippet, double similarity) {
    }

    /** 資料指紋：切塊數與最後建立時間。 */
    public String fingerprint(UUID projectId) {
        return jdbc.sql("SELECT count(*) || ':' || coalesce(max(c.created_at)::text, '') " + PROJECT_CHUNKS)
                .param("p", projectId).query(String.class).single();
    }

    /** 上次建立時的指紋。 */
    public Optional<String> builtFingerprint(UUID projectId) {
        return jdbc.sql("SELECT fingerprint FROM vector_space_build WHERE project_id = ?").param(projectId)
                .query(String.class).optional();
    }

    /** 上次建立的資訊（built_at、points）。 */
    public Optional<Map<String, Object>> buildInfo(UUID projectId) {
        return jdbc.sql("SELECT built_at, points FROM vector_space_build WHERE project_id = ?").param(projectId)
                .query().listOfRows().stream().findFirst();
    }

    /** 所有專案 id。 */
    public List<UUID> projects() {
        return jdbc.sql("SELECT id FROM project ORDER BY created_at").query(UUID.class).list();
    }

    /** 專案所有切塊的向量（依切塊 id 排序，結果穩定）。 */
    public List<Vector> vectors(UUID projectId) {
        return jdbc.sql("SELECT DISTINCT c.id, c.embedding::text AS v " + PROJECT_CHUNKS + " ORDER BY c.id")
                .param("p", projectId)
                .query((rs, n) -> new Vector(rs.getObject("id", UUID.class), parse(rs.getString("v")))).list();
    }

    /** pgvector 文字格式「[0.1,0.2,…]」轉成 float[]。 */
    static float[] parse(String text) {
        String body = text.substring(text.indexOf('[') + 1, text.lastIndexOf(']'));
        if (body.isBlank()) {
            return new float[0];
        }
        String[] parts = body.split(",");
        float[] out = new float[parts.length];
        for (int i = 0; i < parts.length; i++) {
            out[i] = Float.parseFloat(parts[i].strip());
        }
        return out;
    }

    /** 以新座標整批取代，並記錄指紋。 */
    @Transactional
    public void replace(UUID projectId, List<UUID> chunkIds, float[][] coords, String fingerprint, Instant now) {
        jdbc.sql("DELETE FROM chunk_projection WHERE project_id = ?").param(projectId).update();
        MapSqlParameterSource[] batch = new MapSqlParameterSource[chunkIds.size()];
        for (int i = 0; i < chunkIds.size(); i++) {
            batch[i] = new MapSqlParameterSource("p", projectId).addValue("c", chunkIds.get(i))
                    .addValue("x", coords[i][0]).addValue("y", coords[i][1]).addValue("z", coords[i][2]);
        }
        named.batchUpdate("INSERT INTO chunk_projection (project_id, chunk_id, x, y, z) VALUES (:p, :c, :x, :y, :z)", batch);
        jdbc.sql("""
                INSERT INTO vector_space_build (project_id, fingerprint, built_at, points) VALUES (?, ?, ?, ?)
                ON CONFLICT (project_id) DO UPDATE SET fingerprint = EXCLUDED.fingerprint, built_at = EXCLUDED.built_at,
                    points = EXCLUDED.points
                """).params(projectId, fingerprint, Timestamp.from(now), chunkIds.size()).update();
    }

    /** 專案的點（座標＋切塊資訊；同一切塊在多份文件時取一份）。 */
    public List<Point> points(UUID projectId, int limit) {
        return jdbc.sql("""
                SELECT DISTINCT ON (c.id) c.id, d.id AS doc, d.source_name, c.kind, c.page_from,
                    c.heading_path ->> (jsonb_array_length(c.heading_path) - 1) AS heading,
                    left(regexp_replace(c.content, '\\s+', ' ', 'g'), 120) AS snippet, p.x, p.y, p.z
                FROM chunk_projection p JOIN document_chunk c ON c.id = p.chunk_id
                JOIN parse_task t ON t.document_id = c.document_id JOIN document d ON d.task_id = t.id
                WHERE p.project_id = :p AND d.project_id = :p
                ORDER BY c.id
                LIMIT :lim
                """).param("p", projectId).param("lim", limit)
                .query((rs, n) -> new Point(rs.getObject("id", UUID.class), rs.getObject("doc", UUID.class),
                        rs.getString("source_name"), rs.getString("kind"), rs.getInt("page_from"), rs.getString("heading"),
                        rs.getString("snippet"), rs.getFloat("x"), rs.getFloat("y"), rs.getFloat("z"))).list();
    }

    /** 某切塊在專案內真正的 k 近鄰（以原始向量的餘弦距離，不是降維後的距離）。 */
    public List<Neighbor> neighbors(UUID projectId, UUID chunkId, int k) {
        return jdbc.sql("""
                SELECT * FROM (
                    SELECT DISTINCT ON (c.id) c.id, d.id AS doc, d.source_name, c.kind, c.page_from,
                        c.heading_path ->> (jsonb_array_length(c.heading_path) - 1) AS heading,
                        left(regexp_replace(c.content, '\\s+', ' ', 'g'), 120) AS snippet,
                        1 - (c.embedding <=> (SELECT embedding FROM document_chunk WHERE id = :c)) AS sim
                    """ + PROJECT_CHUNKS + """
                      AND c.id <> :c
                    ORDER BY c.id) x
                ORDER BY sim DESC
                LIMIT :k
                """).param("p", projectId).param("c", chunkId).param("k", k)
                .query((rs, n) -> new Neighbor(rs.getObject("id", UUID.class), rs.getObject("doc", UUID.class),
                        rs.getString("source_name"), rs.getString("kind"), rs.getInt("page_from"), rs.getString("heading"),
                        rs.getString("snippet"), rs.getDouble("sim"))).list();
    }
}
