package io.docrefinery.storage.ai;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * AI 呼叫結果快取（ai_result_cache）：同樣的「種類＋模型＋用途＋完整輸入」直接沿用結果，不再呼叫。
 * 鍵含完整 prompt，提示詞一改就自然失效。
 */
@Component
public class AiResultCacheStore {

    private final JdbcClient jdbc;

    public AiResultCacheStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** 快取鍵：各部分以換行與 NUL 分隔後取 SHA-256。 */
    public static String key(String kind, String model, String purpose, String... inputs) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update((kind + "\n" + model + "\n" + purpose).getBytes(StandardCharsets.UTF_8));
            for (String in : inputs) {
                md.update((byte) 0);
                md.update((in == null ? "" : in).getBytes(StandardCharsets.UTF_8));
            }
            return HexFormat.of().formatHex(md.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 取快取結果；命中時累計次數。 */
    public Optional<String> get(String key, Instant now) {
        return jdbc.sql("""
                UPDATE ai_result_cache SET hits = hits + 1, last_hit_at = :now WHERE cache_key = :key RETURNING result
                """).param("now", Timestamp.from(now)).param("key", key).query(String.class).optional();
    }

    /** 寫入（同鍵已存在不覆蓋：並行時先寫先贏，結果等價）。 */
    public void put(String key, String kind, String model, String purpose, String result, Instant now) {
        jdbc.sql("""
                INSERT INTO ai_result_cache (cache_key, kind, model, purpose, result, created_at)
                VALUES (:key, :kind, :model, :purpose, :result, :now) ON CONFLICT (cache_key) DO NOTHING
                """).param("key", key).param("kind", kind).param("model", model).param("purpose", purpose)
                .param("result", result).param("now", Timestamp.from(now)).update();
    }
}
