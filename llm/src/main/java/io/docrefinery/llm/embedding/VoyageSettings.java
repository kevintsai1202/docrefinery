package io.docrefinery.llm.embedding;

/**
 * Voyage 向量化設定。
 *
 * @param baseUrl    API 位址，例如 https://api.voyageai.com
 * @param apiKey     金鑰（.env 的 VOYAGE_API_KEY）
 * @param model      模型，例如 voyage-4
 * @param dimensions 輸出維度（voyage-4 可選 2048／1024／512／256）；換維度須重建索引
 * @param batchSize  每次請求的文字數上限
 */
public record VoyageSettings(String baseUrl, String apiKey, String model, int dimensions, int batchSize) {
}
