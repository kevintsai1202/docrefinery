-- AI 呼叫結果快取（2026-11-08）：同樣的「模型＋用途＋完整輸入」直接沿用結果，不再呼叫（省額度）。
-- 鍵是遮罩前完整 prompt 的 SHA-256，prompt 文字（含提示詞說明）一改就自然失效；重寫的 prompt 不同，不會命中。
CREATE TABLE ai_result_cache (
    cache_key    VARCHAR(64)  PRIMARY KEY,
    -- llm／jev
    kind         VARCHAR(16)  NOT NULL,
    model        VARCHAR(128) NOT NULL,
    purpose      VARCHAR(64)  NOT NULL,
    -- 結果：LLM 為文字，Jev 為 JSON
    result       TEXT         NOT NULL,
    hits         INTEGER      NOT NULL DEFAULT 0,
    created_at   TIMESTAMP WITH TIME ZONE NOT NULL,
    last_hit_at  TIMESTAMP WITH TIME ZONE
);

-- 供應商端 prompt caching 命中的輸入 token（OpenAI 相容 API 的 prompt_tokens_details.cached_tokens），未回傳為 NULL
ALTER TABLE ai_call_log ADD COLUMN cached_tokens INTEGER;
