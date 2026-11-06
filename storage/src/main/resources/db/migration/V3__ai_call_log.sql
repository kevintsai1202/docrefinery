-- M2c：對外 AI 呼叫稽核紀錄（LLM、Jev、Voyage）。
-- 預設只存遮罩後輸入的 SHA-256 與長度；input_text／output_text 僅在設定允許時填入（仍是遮罩後內容）。

CREATE TABLE ai_call_log (
    id                 UUID PRIMARY KEY,
    tenant_id          VARCHAR(64)  NOT NULL,
    -- 供應商：meta、typesafe、voyage
    provider           VARCHAR(32)  NOT NULL,
    model              VARCHAR(128) NOT NULL,
    -- 用途：summary、classify-topic、rerank、embed-document…
    purpose            VARCHAR(64)  NOT NULL,
    -- 關聯的任務或文件 ID
    correlation_id     VARCHAR(128),
    input_sha256       VARCHAR(64)  NOT NULL,
    input_chars        INTEGER      NOT NULL,
    output_chars       INTEGER      NOT NULL,
    input_text         TEXT,
    output_text        TEXT,
    prompt_tokens      INTEGER,
    -- 含推理 token
    completion_tokens  INTEGER,
    finish_reason      VARCHAR(32),
    status             VARCHAR(16)  NOT NULL,
    error              TEXT,
    latency_ms         BIGINT       NOT NULL,
    created_at         TIMESTAMP WITH TIME ZONE NOT NULL
);

-- 用量統計（依租戶、供應商、時間）與依任務追查
CREATE INDEX ix_ai_call_log_tenant_time ON ai_call_log (tenant_id, created_at);
CREATE INDEX ix_ai_call_log_correlation ON ai_call_log (correlation_id);
