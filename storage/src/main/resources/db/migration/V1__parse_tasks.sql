-- M2a：解析任務、分批結果、解析結果（快取）
-- 所有表先帶 tenant_id，M2a 固定 'default'，M2b 多租戶時不必再改結構。

CREATE TABLE parsed_document (
    id              UUID PRIMARY KEY,
    tenant_id       VARCHAR(64)  NOT NULL,
    source_sha256   VARCHAR(64)  NOT NULL,
    source_name     VARCHAR(512) NOT NULL,
    engine          VARCHAR(64)  NOT NULL,
    engine_version  VARCHAR(64),
    schema_version  VARCHAR(16)  NOT NULL,
    page_count      INTEGER      NOT NULL,
    issue_count     INTEGER      NOT NULL,
    -- 合併後的 UnifiedDoc JSON
    content         JSONB        NOT NULL,
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    -- 解析快取鍵：同租戶、同內容、同引擎、同結構版本只解析一次
    CONSTRAINT uq_parsed_document_cache UNIQUE (tenant_id, source_sha256, engine, schema_version)
);

CREATE TABLE parse_task (
    id               UUID PRIMARY KEY,
    tenant_id        VARCHAR(64)  NOT NULL,
    source_name      VARCHAR(512) NOT NULL,
    source_sha256    VARCHAR(64)  NOT NULL,
    content_type     VARCHAR(255),
    size_bytes       BIGINT       NOT NULL,
    -- 原始檔在物件儲存的鍵
    object_key       VARCHAR(512) NOT NULL,
    engine           VARCHAR(64)  NOT NULL,
    status           VARCHAR(16)  NOT NULL,
    attempts         INTEGER      NOT NULL,
    max_attempts     INTEGER      NOT NULL,
    batch_size       INTEGER      NOT NULL,
    -- 總頁數；非 PDF 或尚未讀取時為 NULL
    total_pages      INTEGER,
    pages_done       INTEGER      NOT NULL,
    last_error       TEXT,
    -- 解析中任務的租約到期時間；過期代表 worker 可能已當掉，可被重新認領
    lease_expires_at TIMESTAMP WITH TIME ZONE,
    document_id      UUID REFERENCES parsed_document (id),
    created_at       TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at       TIMESTAMP WITH TIME ZONE NOT NULL,
    version          BIGINT       NOT NULL,
    CONSTRAINT ck_parse_task_status CHECK (status IN ('QUEUED', 'PARSING', 'PARSED', 'FAILED'))
);

-- worker 撿任務：依狀態 + 建立時間
CREATE INDEX ix_parse_task_claim ON parse_task (status, created_at);
-- 上傳去重：找同雜湊的進行中任務
CREATE INDEX ix_parse_task_sha ON parse_task (tenant_id, source_sha256);

CREATE TABLE parse_task_batch (
    id          UUID PRIMARY KEY,
    task_id     UUID    NOT NULL REFERENCES parse_task (id) ON DELETE CASCADE,
    batch_no    INTEGER NOT NULL,
    first_page  INTEGER NOT NULL,
    last_page   INTEGER NOT NULL,
    -- 該批的 UnifiedDoc JSON；合併成功後整批刪除
    content     JSONB   NOT NULL,
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_parse_task_batch UNIQUE (task_id, batch_no)
);
