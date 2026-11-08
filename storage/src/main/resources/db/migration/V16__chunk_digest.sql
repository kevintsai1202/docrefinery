-- 章節摘要與文件摘要（RAG 父子檢索的父層，2026-11-08 規劃階段 1）。
-- 摘要屬於解析結果（內容相同的文件在專案間共用），掛在 parsed_document 上。

-- 摘要狀態：PENDING → DIGESTING（已領取，有租約）→ DIGESTED／FAILED。
-- 只有建完索引（index_status = INDEXED）的解析結果會被領取；既有資料預設 PENDING，會自動補做。
ALTER TABLE parsed_document
    ADD COLUMN digest_status     VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    ADD COLUMN digest_started_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN digest_error      TEXT;

CREATE INDEX ix_parsed_document_digest_status ON parsed_document (digest_status);

CREATE TABLE chunk_digest (
    id               UUID PRIMARY KEY,
    document_id      UUID         NOT NULL REFERENCES parsed_document (id) ON DELETE CASCADE,
    -- SECTION（章節）／DOCUMENT（整份文件，每份一筆）
    level            VARCHAR(16)  NOT NULL,
    -- 文件內序號（章節依出現順序 0 起；文件摘要為 -1）
    ordinal          INTEGER      NOT NULL,
    -- 章節標題路徑 JSON 陣列（文件摘要為 []）
    heading_path     JSONB        NOT NULL,
    -- 涵蓋的切塊 id JSON 陣列：切塊 → 章節以 chunk_ids @> '["<id>"]' 查（章節不一定連續，不用序號範圍）
    chunk_ids        JSONB        NOT NULL,
    page_from        INTEGER      NOT NULL,
    page_to          INTEGER      NOT NULL,
    content          TEXT         NOT NULL,
    -- 摘要與原文字數；token 為估計值（中日韓字 1 字 1 token，其餘 4 字元 1 token），供預算判斷
    char_count       INTEGER      NOT NULL,
    token_estimate   INTEGER      NOT NULL,
    -- 原文（章節內切塊或整份文件）的估計 token，決定要送原文還是摘要
    source_tokens    INTEGER      NOT NULL,
    embedding        vector(1024) NOT NULL,
    embedding_model  VARCHAR(128) NOT NULL,
    model            VARCHAR(128),
    created_at       TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_chunk_digest UNIQUE (document_id, level, ordinal)
);

CREATE INDEX ix_chunk_digest_document ON chunk_digest (document_id);
CREATE INDEX ix_chunk_digest_chunks ON chunk_digest USING gin (chunk_ids jsonb_path_ops);
CREATE INDEX ix_chunk_digest_embedding ON chunk_digest USING hnsw (embedding vector_cosine_ops);
