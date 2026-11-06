package io.docrefinery.adapters.docling;

import java.time.Duration;

/**
 * docling-serve 連線與轉換設定。
 *
 * @param baseUrl         服務位址，例如 {@code http://localhost:5001}
 * @param connectTimeout  連線逾時
 * @param readTimeout     讀取逾時；CPU 解析大檔可能要數分鐘，須大於 docling-serve 的
 *                        {@code DOCLING_SERVE_MAX_SYNC_WAIT}
 * @param tableMode       表格結構模型模式：{@code accurate}（預設，較準）或 {@code fast}
 * @param documentTimeout 單份文件的處理上限，傳給 docling-serve 的 {@code document_timeout}
 */
public record DoclingSettings(
        String baseUrl,
        Duration connectTimeout,
        Duration readTimeout,
        String tableMode,
        Duration documentTimeout) {

    /** 本機 CPU 環境的預設值：讀取等 15 分鐘、單檔上限 10 分鐘、表格用 accurate 模式。 */
    public static DoclingSettings defaults(String baseUrl) {
        return new DoclingSettings(baseUrl, Duration.ofSeconds(10), Duration.ofMinutes(15),
                "accurate", Duration.ofMinutes(10));
    }
}
