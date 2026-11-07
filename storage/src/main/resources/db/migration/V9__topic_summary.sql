-- 報告×議題摘要（GraphRAG 規劃 6、9.1 ⑤⑥）：每份文件每個議題一筆，重點附來源切塊。
-- 摘要是導覽用，數字以切塊原文為準。

-- 文件的摘要狀態：PENDING → SUMMARIZING（已領取，有租約）→ SUMMARIZED／FAILED。
-- 只有歸類完成（classify_status = CLASSIFIED）的文件會被領取。
ALTER TABLE document
    ADD COLUMN summary_status     VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    ADD COLUMN summary_started_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN summary_error      TEXT;

CREATE INDEX ix_document_summary_status ON document (summary_status);

CREATE TABLE topic_summary (
    id                       UUID PRIMARY KEY,
    document_id              UUID         NOT NULL REFERENCES document (id) ON DELETE CASCADE,
    topic                    VARCHAR(100) NOT NULL,
    -- 重點陣列：[{text, sources:[{chunkId, ordinal, pageFrom}], support, needsReview}]
    points                   JSONB        NOT NULL,
    -- 摘要用到的切塊 id
    chunk_ids                JSONB        NOT NULL,
    -- 輸入指紋（切塊 id 排序後的雜湊）：輸入沒變就不重做，人工改判只重做受影響的議題
    fingerprint              VARCHAR(64)  NOT NULL,
    -- 因待審而未納入的切塊數
    excluded_pending_review  INTEGER      NOT NULL,
    model                    VARCHAR(128),
    created_at               TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_topic_summary UNIQUE (document_id, topic)
);
