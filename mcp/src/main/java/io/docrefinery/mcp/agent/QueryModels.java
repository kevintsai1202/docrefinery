package io.docrefinery.mcp.agent;

import io.docrefinery.pipeline.retrieval.RetrievalModels;
import io.docrefinery.pipeline.retrieval.RetrievalOptions;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 查詢 agent 黑板上的型別（Embabel 依型別串接 action：參數是前置條件，回傳值放上黑板）。
 */
public final class QueryModels {

    private QueryModels() {
    }

    /**
     * 提問。
     *
     * @param runId    執行紀錄 id（query_run）
     * @param answers  使用者對反問的補充（{條件: 回答}）
     * @param strategy 指定策略（null 由 agent 判斷）
     */
    public record QueryRequest(UUID runId, UUID projectId, String question, Map<String, String> answers,
                               String strategy) {
    }

    /** 問題類型。 */
    public enum QuestionType {
        /** 單一數字、定義或事實。 */
        FACT,
        /** 一個主題的完整說明或一張表的上下文。 */
        SECTION,
        /** 整體概況、跨文件比較或趨勢。 */
        TREND,
        /** 需要逐段細讀整份文件。 */
        FULL
    }

    /**
     * 分析結果。
     *
     * @param question 補上反問回答後的問題（送檢索與生成用）
     * @param missing  缺的條件（要反問）；不缺為 null
     */
    public record QuestionAnalysis(QueryRequest request, String question, QuestionType type, Clarification missing) {
    }

    /** 選定的策略。 */
    public record StrategyChoice(QuestionAnalysis analysis, String name, RetrievalOptions options, String reason) {
    }

    /** 檢索結果。 */
    public record Retrieved(StrategyChoice choice, RetrievalModels.Result result) {
    }

    /**
     * 補上表格事實後的內容（數字題、趨勢題：依指標直接查全部文件、全部期間的數值，不受段落上限影響）。
     *
     * @param facts 表格事實（kind FACTS）；沒有為空
     */
    public record Enriched(Retrieved retrieved, List<RetrievalModels.Context> facts, String note) {
    }

    /**
     * 引用來源。
     *
     * @param n 回答中的編號〔n〕
     */
    public record Citation(int n, String kind, String sourceName, int pageFrom, int pageTo, String label) {
    }

    /**
     * 反問。
     *
     * @param key        條件代碼（例如 period）；使用者回答後放在 answers 帶回
     * @param options    建議選項（使用者也可自行填寫）
     */
    public record Clarification(String key, String question, List<String> options, boolean allowOther) {
    }

    /**
     * 結果：回答或反問擇一。
     *
     * @param kind    ANSWER／CLARIFY
     * @param support Jev 判斷回答有依據的機率（沒有檢查為 null）
     */
    public record QueryOutcome(String kind, String answer, List<Citation> citations, Double support,
                               Clarification clarification, String strategy, int contextTokens, List<Source> sources,
                               Object report) {

        public static QueryOutcome clarify(Clarification c) {
            return new QueryOutcome("CLARIFY", null, List.of(), null, c, null, 0, List.of(), null);
        }
    }

    /**
     * 送進回答的一段資料（編號與回答中的〔n〕一致），給前端列出關聯的文件、表格、圖片。
     *
     * @param kind      CHUNK／SECTION／DOCUMENT_DIGEST／FACTS…（見 RetrievalModels.Context）
     * @param chunkKind 單一切塊時的種類（TEXT／TABLE／IMAGE…）；其他為 null
     * @param blockIds  單一切塊時的區塊參照（圖片用來找原圖）
     * @param text      送進回答的內容（最多 {@value #MAX_TEXT} 字，超過截斷加「…」）；前端點引用時直接顯示，
     *                  不是單一切塊的來源（表格事實、章節、文件摘要）只能靠這個看內容
     */
    public record Source(int n, String kind, String chunkKind, java.util.UUID documentId, String sourceName,
                         int pageFrom, int pageTo, String label, java.util.UUID chunkId, List<String> blockIds,
                         int tokens, String text) {

        /** 內容保留的字數上限（章節、整份文件的內容可能很長，查詢紀錄不必整段存）。 */
        public static final int MAX_TEXT = 6000;

        /** 由送進回答的內容建立（n 從 1 起算）。 */
        public static Source of(int n, RetrievalModels.Context c) {
            String t = c.text();
            if (t != null && t.length() > MAX_TEXT) {
                t = t.substring(0, MAX_TEXT) + "…";
            }
            return new Source(n, c.kind(), c.chunkKind(), c.documentId(), c.sourceName(), c.pageFrom(), c.pageTo(),
                    c.label(), c.chunkId(), c.blockIds() == null ? List.of() : c.blockIds(), c.tokens(), t);
        }
    }
}
