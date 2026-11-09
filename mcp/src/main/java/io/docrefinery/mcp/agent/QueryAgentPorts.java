package io.docrefinery.mcp.agent;

import io.docrefinery.mcp.agent.QueryModels.Citation;
import io.docrefinery.mcp.agent.QueryModels.QuestionType;
import io.docrefinery.pipeline.retrieval.RetrievalModels;
import io.docrefinery.pipeline.retrieval.RetrievalOptions;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 查詢 agent 的外部依賴（api 實作：Jev、檢索、LLMGateway、設定、執行紀錄）。
 */
public interface QueryAgentPorts {

    /** Jev 判斷問題類型。 */
    QuestionType questionType(String question);

    /** 某個 action 是否啟用（設定 query.actions.<名稱>）。 */
    boolean actionEnabled(UUID projectId, String action);

    /**
     * 問題缺的條件（例如未指定期間而專案資料有多期）；不缺時為 empty。
     *
     * @param type     問題類型（地區等維度只在查數字、趨勢時問）
     * @param answered 已回答過的條件（不再問）
     */
    Optional<QueryModels.Clarification> missingCondition(UUID projectId, String question, QuestionType type,
            java.util.Set<String> answered);

    /** 依問題類型（或指定名稱）取策略：名稱與檢索選項。 */
    Strategy strategy(UUID projectId, QuestionType type, String override);

    /** 策略。 */
    record Strategy(String name, RetrievalOptions options, String reason) {
    }

    /** 檢索。 */
    RetrievalModels.Result retrieve(UUID projectId, String question, RetrievalOptions options);

    /**
     * 表格事實：解析問題中的指標（有把握才採用），查全部文件、全部期間的數值，整理成一段內容。
     *
     * @param answers 使用者對反問的回答（地區等維度轉成篩選）
     * @return 事實內容與說明（沒有把握的指標為 empty，說明寫原因）
     */
    Facts facts(UUID projectId, String question, java.util.Map<String, String> answers);

    /**
     * 圖譜路線：問題提到多個地區或年度（或有比較字眼）時，依圖譜替每個地區、年度挑相連文件的摘要，
     * 確保每個都有代表。沒觸發時 contexts 為空。
     */
    default GraphContexts graph(UUID projectId, String question) {
        return new GraphContexts(List.of(), "未啟用圖譜");
    }

    /** 圖譜路線結果。 */
    record GraphContexts(List<RetrievalModels.Context> contexts, String note) {
    }

    /** 表格事實結果。 */
    record Facts(Optional<RetrievalModels.Context> context, String note) {
    }

    /**
     * 依內容回答（LLMGateway），逐句以〔n〕引用，並以 Jev 檢查依據。
     *
     * @param contexts 送 LLM 的內容（編號依序為 1..n）
     */
    Generated generate(UUID runId, String question, List<RetrievalModels.Context> contexts);

    /** 生成結果。 */
    record Generated(String answer, List<Citation> citations, Double support) {
    }

    /**
     * 圖文報告：依回答與送進回答的內容（編號 1..n），排出符合元件目錄的版面 JSON（json-render 的 flat spec），
     * 圖表、關鍵數字與表格的數值須出現在所引用的內容中。預設不產生。
     */
    default Report report(UUID runId, UUID projectId, String question, String questionType, String answer,
                          List<RetrievalModels.Context> contexts) {
        return new Report(null, "未提供圖文報告");
    }

    /**
     * 圖文報告結果。
     *
     * @param spec 版面（null＝不產生或驗證失敗，前端只顯示文字回答）
     * @param note 說明（拿掉幾個驗證不過的圖表等）
     */
    record Report(Object spec, String note) {
    }

    /** 執行紀錄：開始步驟。 */
    long startStep(UUID runId, String action, String label);

    /** 執行紀錄：結束步驟。 */
    void finishStep(long stepId, String status, Object detail);

    /** 執行紀錄：問題類型與策略。 */
    void plan(UUID runId, String questionType, String strategy);
}
