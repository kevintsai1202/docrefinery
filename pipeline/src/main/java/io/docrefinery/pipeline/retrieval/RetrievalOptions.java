package io.docrefinery.pipeline.retrieval;

/**
 * 檢索選項（設定頁 retrieval.*，API 可逐次覆寫）。
 *
 * @param keywords        是否以 LLM 抽關鍵字（關閉時只用問題原文命中的專案詞彙）
 * @param useDigests      是否同時檢索章節與文件摘要的向量（命中摘要帶出其切塊）
 * @param vectorMinScore  向量相似度門檻（不設 top-k，以分數篩選）
 * @param maxCandidates   候選上限（保護資料庫與 Jev 成本的安全上限，不是 top-k）
 * @param filter          篩選方式
 * @param jevThreshold    Jev「含回答所需資料」機率門檻
 * @param rerankThreshold 重排分數門檻
 * @param rerankKeep      RERANK_JEV 時重排後最多送幾筆給 Jev
 * @param expansion       擴展方式；AUTO 由 Jev 判斷
 * @param tokenBudget     送 LLM 的估計 token 上限；超過時降級
 */
public record RetrievalOptions(boolean keywords, boolean useDigests, double vectorMinScore, int maxCandidates,
                               Filter filter, double jevThreshold, double rerankThreshold, int rerankKeep,
                               Expansion expansion, int tokenBudget) {

    /** 篩選方式。 */
    public enum Filter {
        /** 不篩選（只靠向量門檻）。 */
        NONE,
        /** 每塊由 Jev 判斷是否含回答所需資料。 */
        JEV,
        /** 先以重排模型粗篩，再由 Jev 判斷。 */
        RERANK_JEV,
        /** 只用重排分數。 */
        RERANK
    }

    /** 擴展層級（由細到粗）。 */
    public enum Expansion {
        /** 由 Jev 依問題判斷。 */
        AUTO,
        /** 只給命中的切塊。 */
        CHUNK,
        /** 給命中切塊所屬的整個章節。 */
        SECTION,
        /** 給章節摘要與文件摘要（概覽、跨文件比較）。 */
        SUMMARY,
        /** 給命中文件的全文。 */
        DOCUMENT
    }

    public RetrievalOptions {
        if (maxCandidates < 1 || tokenBudget < 100 || rerankKeep < 1) {
            throw new IllegalArgumentException("檢索選項不合法");
        }
    }
}
