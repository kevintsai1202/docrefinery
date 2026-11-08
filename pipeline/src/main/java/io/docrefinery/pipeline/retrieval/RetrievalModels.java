package io.docrefinery.pipeline.retrieval;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 檢索流程的資料結構。
 */
public final class RetrievalModels {

    private RetrievalModels() {
    }

    /**
     * 候選切塊。parsedId 與 documentId 都要保留：切塊與摘要屬於解析結果（專案間共用），
     * 議題摘要與表格摘要屬於專案內的文件。
     *
     * @param tracks      命中的軌道（vector、digest、keyword）
     * @param vectorScore 向量相似度（沒有為 NaN）
     */
    public record Candidate(UUID chunkId, UUID parsedId, UUID documentId, String sourceName, int ordinal, String kind,
                            String content, List<String> headingPath, int pageFrom, int pageTo, List<String> blockIds,
                            Set<String> tracks, double vectorScore) {
    }

    /** 篩選後的切塊與分數（沒有為 NaN）。 */
    public record Scored(Candidate candidate, double rerankScore, double jevScore) {
    }

    /**
     * 送 LLM 的一段內容。
     *
     * @param kind   CHUNK／SECTION／SECTION_DIGEST／DOCUMENT_DIGEST／TOPIC_SUMMARY／TABLE_SUMMARY／DOCUMENT
     * @param label  章節標題、議題或表名
     * @param tokens 估計 token
     */
    public record Context(String kind, UUID documentId, String sourceName, int pageFrom, int pageTo, String label,
                          String text, int tokens, UUID chunkId, String chunkKind, List<String> blockIds) {

        /** 不是單一切塊的內容（章節、摘要、表格事實…）：沒有切塊 id、種類與區塊。 */
        public Context(String kind, UUID documentId, String sourceName, int pageFrom, int pageTo, String label,
                       String text, int tokens) {
            this(kind, documentId, sourceName, pageFrom, pageTo, label, text, tokens, null, null, List.of());
        }
    }

    /**
     * 一個步驟的紀錄（對應之後的時間軸與 Embabel action）。
     *
     * @param in     進入此步驟的數量
     * @param out    留下的數量
     * @param tokens 此步驟產出的估計 token（不適用為 0）
     * @param note   補充說明（門檻、降級原因…）
     */
    public record TraceStep(String step, int in, int out, int tokens, long millis, String note) {
    }

    /**
     * 檢索結果。
     *
     * @param expansion 實際採用的擴展層級（可能因預算降級）
     */
    public record Result(String question, List<String> keywords, List<Scored> hits, RetrievalOptions.Expansion expansion,
                         List<Context> contexts, int totalTokens, List<TraceStep> trace) {
    }

    /** 專案內的文件與其解析結果。 */
    public record DocRef(UUID documentId, UUID parsedId, String sourceName) {
    }
}
