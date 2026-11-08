package io.docrefinery.api.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 對外 AI 服務設定（{@code docrefinery.ai.*}）。金鑰來自專案根目錄 .env（不進版控），
 * 對應見 application.yml。金鑰空白時該服務的 Bean 不建立，應用仍可啟動（只做解析）。
 *
 * @param storeContent 稽核紀錄是否保存遮罩後原文；預設只存雜湊與長度
 * @param maxRetries   暫時性錯誤（429、5xx、連線逾時、空回應、壞 JSON）最多重試次數；預設 3（含首次共 4 次）。
 *                     400、401 等請求錯誤不重試
 * @param retryBackoff 第一次重試前的等待，之後每次加倍
 * @param llm          LLM（OpenAI 相容 API）
 * @param jev          Jev（TypeSafe System One）
 * @param voyage       Voyage 向量化
 */
@ConfigurationProperties("docrefinery.ai")
public record AiProperties(
        @DefaultValue("false") boolean storeContent,
        @DefaultValue("3") int maxRetries,
        @DefaultValue("1s") Duration retryBackoff,
        @DefaultValue Llm llm,
        @DefaultValue Jev jev,
        @DefaultValue Voyage voyage) {

    /**
     * LLM 設定。
     *
     * @param apiKey             金鑰（.env 的 API_KEY）
     * @param baseUrl            OpenAI 相容端點
     * @param model              模型 ID
     * @param extractionEffort   抽取用推理強度
     * @param summaryEffort      分段摘要用推理強度
     * @param synthesisEffort    綜合分析用推理強度
     * @param timeout            單次呼叫逾時
     */
    public record Llm(
            @DefaultValue("") String apiKey,
            @DefaultValue("https://api.meta.ai/v1") String baseUrl,
            @DefaultValue("muse-spark-1.3-contributor") String model,
            @DefaultValue("minimal") String extractionEffort,
            @DefaultValue("minimal") String summaryEffort,
            @DefaultValue("medium") String synthesisEffort,
            @DefaultValue("3m") Duration timeout) {
    }

    /**
     * Jev 設定。
     *
     * @param apiKey         金鑰（.env 的 TYPESAFE_API_KEY）
     * @param baseUrl        API 位址
     * @param model          模型 ID
     * @param maxConcurrency 平行請求上限
     * @param timeout        讀取逾時
     */
    public record Jev(
            @DefaultValue("") String apiKey,
            @DefaultValue("https://api.typesafe.ai") String baseUrl,
            @DefaultValue("jev-1.14.0") String model,
            @DefaultValue("8") int maxConcurrency,
            @DefaultValue("60s") Duration timeout) {
    }

    /**
     * Voyage 設定。
     *
     * @param apiKey     金鑰（.env 的 VOYAGE_API_KEY）
     * @param baseUrl    API 位址
     * @param model      模型
     * @param dimensions 輸出維度；換維度須重建向量索引
     * @param batchSize  每批文字數
     * @param timeout    讀取逾時
     * @param rerankModel 重排模型（.env 的 RERANK_MODEL）；空白時不提供 Voyage 重排
     */
    public record Voyage(
            @DefaultValue("") String apiKey,
            @DefaultValue("https://api.voyageai.com") String baseUrl,
            @DefaultValue("voyage-4") String model,
            @DefaultValue("1024") int dimensions,
            @DefaultValue("64") int batchSize,
            @DefaultValue("60s") Duration timeout,
            @DefaultValue("") String rerankModel) {
    }
}
