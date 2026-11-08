package io.docrefinery.pipeline.digest;

import io.docrefinery.core.doc.UnifiedDoc;
import io.docrefinery.pipeline.chunk.Chunk;
import io.docrefinery.pipeline.chunk.ChunkKind;
import io.docrefinery.pipeline.chunk.ChunkerOptions;
import io.docrefinery.pipeline.chunk.StructuralChunker;
import io.docrefinery.storage.chunk.ChunkDigestStore.DigestChunk;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 摘要用的表格完整內容：檢索用的表格切塊可能只放結構（chunk.table-summary-only，沒有數值），
 * 摘要時改用含數值的完整表格，否則 LLM 只能寫「僅提供表架構」。
 * 做法：以「含數值」的選項重新切一次 UnifiedDoc，依 Block id 對回原本的表格切塊（大表格可能被切成多塊，依序接起來）。
 */
public final class FullTableContent {

    private FullTableContent() {
    }

    /**
     * 把表格切塊的內容換成含數值的完整表格；找不到對應的保留原內容。
     *
     * @param chunks  入庫的切塊（依序號）
     * @param doc     解析結果
     * @param options 目前的切塊選項（只把 tableSummaryOnly 改成 false）
     */
    public static List<DigestChunk> apply(List<DigestChunk> chunks, UnifiedDoc doc, ChunkerOptions options) {
        if (chunks.stream().noneMatch(c -> "TABLE".equals(c.kind()))) {
            return chunks;
        }
        ChunkerOptions full = new ChunkerOptions(options.maxChars(), options.tableNotePrefixes(), false);
        // 表格 Block id → 含數值的內容（同一表格被切成多塊時依序接起來）
        Map<String, StringBuilder> byBlock = new LinkedHashMap<>();
        for (Chunk c : new StructuralChunker(full).chunk(doc).chunks()) {
            if (c.kind() != ChunkKind.TABLE) {
                continue;
            }
            for (String id : c.blockIds()) {
                StringBuilder sb = byBlock.computeIfAbsent(id, k -> new StringBuilder());
                if (sb.indexOf(c.content()) < 0) {
                    if (!sb.isEmpty()) {
                        sb.append("\n\n");
                    }
                    sb.append(c.content());
                }
            }
        }
        List<DigestChunk> out = new ArrayList<>(chunks.size());
        for (DigestChunk c : chunks) {
            if (!"TABLE".equals(c.kind())) {
                out.add(c);
                continue;
            }
            StringBuilder content = new StringBuilder();
            for (String id : blockIds(c)) {
                StringBuilder sb = byBlock.get(id);
                if (sb != null && content.indexOf(sb.toString()) < 0) {
                    if (!content.isEmpty()) {
                        content.append("\n\n");
                    }
                    content.append(sb);
                }
            }
            out.add(content.isEmpty() ? c : new DigestChunk(c.id(), c.ordinal(), c.kind(), content.toString(),
                    c.headingPath(), c.pageFrom(), c.pageTo(), c.blockIds()));
        }
        return out;
    }

    /**
     * 圖片切塊附上圖表轉出的數據（圖表轉數據，`ChartTableExtractor`）：摘要與檢索才看得到圖上的數值與類別，
     * 不只圖說。一張圖有多個圖表時依序接上。
     *
     * @param charts 圖片 Block id → 圖表數據文字（一張圖多個圖表已合併）
     */
    public static List<DigestChunk> withCharts(List<DigestChunk> chunks, Map<String, String> charts) {
        if (charts.isEmpty()) {
            return chunks;
        }
        List<DigestChunk> out = new ArrayList<>(chunks.size());
        for (DigestChunk c : chunks) {
            if (!"IMAGE".equals(c.kind())) {
                out.add(c);
                continue;
            }
            StringBuilder content = new StringBuilder(c.content());
            for (String id : blockIds(c)) {
                String data = charts.get(id);
                if (data != null && content.indexOf(data) < 0) {
                    content.append("\n\n圖表數據：\n").append(data);
                }
            }
            out.add(content.length() == c.content().length() ? c : new DigestChunk(c.id(), c.ordinal(), c.kind(),
                    content.toString(), c.headingPath(), c.pageFrom(), c.pageTo(), c.blockIds()));
        }
        return out;
    }

    private static List<String> blockIds(DigestChunk c) {
        return c.blockIds() == null ? List.of() : c.blockIds();
    }
}
