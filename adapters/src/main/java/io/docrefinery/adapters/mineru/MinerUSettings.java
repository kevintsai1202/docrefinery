package io.docrefinery.adapters.mineru;

import java.time.Duration;

/**
 * MinerU V1 API 連線設定。
 *
 * @param baseUrl      服務位址，例如 {@code http://localhost:8000}
 * @param readTimeout  單次 HTTP 讀取逾時
 * @param pollInterval 輪詢任務狀態的間隔
 * @param maxWait      從送出到完成的總等待上限，超過即視為失敗
 */
public record MinerUSettings(String baseUrl, Duration readTimeout, Duration pollInterval, Duration maxWait) {

    /** 預設：讀取 2 分鐘、每 3 秒輪詢、最多等 30 分鐘。 */
    public static MinerUSettings defaults(String baseUrl) {
        return new MinerUSettings(baseUrl, Duration.ofMinutes(2), Duration.ofSeconds(3), Duration.ofMinutes(30));
    }
}
