package io.docrefinery.api.web;

import io.docrefinery.api.vector.VectorSpaceService;
import io.docrefinery.storage.chunk.DocumentChunkStore;
import io.docrefinery.storage.vector.VectorSpaceStore;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * 管理介面的資料：專案的向量空間（3D 座標、k 近鄰、重算）與文件的切塊清單（依序，含內容與區塊參照）。
 */
@RestController
public class VectorSpaceController {

    private final VectorSpaceService vectors;
    private final JdbcClient jdbc;
    private final DocumentChunkStore chunks;

    public VectorSpaceController(VectorSpaceService vectors, JdbcClient jdbc, DocumentChunkStore chunks) {
        this.vectors = vectors;
        this.jdbc = jdbc;
        this.chunks = chunks;
    }

    /** 專案的向量空間（點與建立資訊）。 */
    @GetMapping("/api/v1/projects/{id}/vector-space")
    public VectorSpaceService.View view(@PathVariable UUID id) {
        return vectors.view(id);
    }

    /** 某切塊的 k 近鄰。 */
    @GetMapping("/api/v1/projects/{id}/vector-space/neighbors")
    public List<VectorSpaceStore.Neighbor> neighbors(@PathVariable UUID id, @RequestParam("chunk") UUID chunk,
                                                    @RequestParam(value = "k", defaultValue = "8") int k) {
        return vectors.neighbors(id, chunk, k);
    }

    /** 立即重算。 */
    @PostMapping("/api/v1/projects/{id}/vector-space/rebuild")
    public Map<String, Object> rebuild(@PathVariable UUID id) {
        return Map.of("points", vectors.rebuild(id));
    }

    /** 切塊（管理介面瀏覽用）：含完整內容、標題路徑、頁碼、區塊參照。 */
    public record ChunkView(UUID id, int ordinal, String kind, List<String> headingPath, int pageFrom, int pageTo,
                            List<String> blockIds, String content) {
    }

    /** 文件的切塊清單（依序號）。 */
    @GetMapping("/api/v1/documents/{id}/chunks")
    public List<ChunkView> chunks(@PathVariable UUID id) {
        UUID parsed = jdbc.sql("SELECT t.document_id FROM document d JOIN parse_task t ON t.id = d.task_id WHERE d.id = ?")
                .param(id).query(UUID.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到文件或尚未解析：" + id));
        return chunks.listChunkDetails(parsed).stream().map(c -> new ChunkView(c.id(), c.ordinal(), c.kind(),
                c.headingPath(), c.pageFrom(), c.pageTo(), c.blockIds(), c.content())).toList();
    }
}
