-- M3.5：切塊與向量（GraphRAG 規劃 9.1 ⑦）。
-- 向量維度固定 1024（voyage-4／voyage-4-large 預設）；換模型或維度須重建整個向量庫。
-- 1024 維在 pgvector 的 HNSW 上限（vector 2000 維）內；改 2048 維須改 halfvec。

CREATE EXTENSION IF NOT EXISTS vector;
-- trigram：關鍵字軌道的 ILIKE 用 GIN 索引加速（查詢字串 3 字以上才用得到索引，2 字中文退回循序掃描）
CREATE EXTENSION IF NOT EXISTS pg_trgm;

-- 解析結果的索引狀態：PENDING（待切塊向量化）→ INDEXING（已領取，有租約）→ INDEXED／FAILED。
-- 既有資料一律 PENDING：第一次以有效的向量金鑰啟動時會補建全部索引。
ALTER TABLE parsed_document
    ADD COLUMN index_status     VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    ADD COLUMN index_error      TEXT,
    ADD COLUMN index_started_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN indexed_at       TIMESTAMP WITH TIME ZONE;

CREATE INDEX ix_parsed_document_index_status ON parsed_document (index_status);

CREATE TABLE document_chunk (
    id               UUID PRIMARY KEY,
    tenant_id        VARCHAR(64)  NOT NULL,
    document_id      UUID         NOT NULL REFERENCES parsed_document (id) ON DELETE CASCADE,
    -- 文件內序號（0 起）
    ordinal          INTEGER      NOT NULL,
    -- TEXT／TABLE／IMAGE
    kind             VARCHAR(16)  NOT NULL,
    -- 切塊內容（Markdown）
    content          TEXT         NOT NULL,
    -- 標題路徑 JSON 陣列
    heading_path     JSONB        NOT NULL,
    page_from        INTEGER      NOT NULL,
    page_to          INTEGER      NOT NULL,
    -- 溯源：涵蓋的 Block id JSON 陣列（bbox 由 id 回查 parsed_document.content）
    block_ids        JSONB        NOT NULL,
    embedding        vector(1024) NOT NULL,
    -- 例如 voyage:voyage-4-large；換模型時據此判斷要重建
    embedding_model  VARCHAR(128) NOT NULL,
    created_at       TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_document_chunk_ordinal UNIQUE (document_id, ordinal)
);

CREATE INDEX ix_document_chunk_tenant ON document_chunk (tenant_id);
CREATE INDEX ix_document_chunk_embedding ON document_chunk USING hnsw (embedding vector_cosine_ops);
CREATE INDEX ix_document_chunk_content_trgm ON document_chunk USING gin (content gin_trgm_ops);
