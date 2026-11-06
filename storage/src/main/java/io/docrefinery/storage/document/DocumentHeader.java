package io.docrefinery.storage.document;

import java.time.Instant;
import java.util.UUID;

/**
 * 解析結果的標頭（不含正文 content）。只需要中繼資料時一律用它，
 * 不要用 {@code findById} 載入整個實體——實體會連同可能數 MB 的 content 一起讀出。
 *
 * @param id            解析結果 id
 * @param tenantId      租戶
 * @param sourceSha256  原始檔雜湊
 * @param sourceName    原始檔名
 * @param engine        解析引擎
 * @param engineVersion 引擎版本
 * @param schemaVersion UnifiedDoc 結構版本
 * @param pageCount     頁數
 * @param issuesJson    解析問題（JSON 陣列字串，來自資料庫產生欄位）
 * @param createdAt     建立時間
 */
public record DocumentHeader(
        UUID id,
        String tenantId,
        String sourceSha256,
        String sourceName,
        String engine,
        String engineVersion,
        String schemaVersion,
        int pageCount,
        String issuesJson,
        Instant createdAt) {
}
