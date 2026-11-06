package io.docrefinery.llm.chat;

/**
 * LLM 用途分類，決定推理強度（reasoning effort）。
 * 實測 Muse Spark：minimal 約 3.4 秒／295 token，high 約 10 秒／1,179 token。
 */
public enum ModelRole {
    /** 欄位抽取、格式轉換：minimal。 */
    EXTRACTION,
    /** 分段摘要（map 階段）：minimal。 */
    SUMMARY,
    /** 跨段綜合（reduce 階段）、全局分析：medium。 */
    SYNTHESIS
}
