package io.docrefinery.llm.jev;

/**
 * Jev（TypeSafe System One）設定。
 *
 * @param baseUrl        API 位址，例如 https://api.typesafe.ai
 * @param apiKey         金鑰（.env 的 TYPESAFE_API_KEY）
 * @param model          模型 ID，例如 jev-1.14.0
 * @param maxConcurrency 平行請求上限（重排時用；官方限速 1200 rpm）
 */
public record JevSettings(String baseUrl, String apiKey, String model, int maxConcurrency) {
}
