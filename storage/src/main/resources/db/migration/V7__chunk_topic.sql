-- 切塊議題歸類（GraphRAG 規劃 9.1 ④）：每份文件（一次上傳）的每個切塊，以 Jev Choice 歸到專案議題或「其他」。
-- 以文件為單位（同一份解析結果可能被不同專案的文件共用，議題清單不同）。

-- 文件的歸類狀態：PENDING → CLASSIFYING（已領取，有租約）→ CLASSIFIED／FAILED。
-- 只有「專案有議題、解析結果已建索引」的文件會被領取；預設專案沒有議題，不會觸發。
ALTER TABLE document
    ADD COLUMN classify_status     VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    ADD COLUMN classify_started_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN classify_error      TEXT;

CREATE INDEX ix_document_classify_status ON document (classify_status);

CREATE TABLE chunk_topic (
    id             UUID PRIMARY KEY,
    document_id    UUID         NOT NULL REFERENCES document (id) ON DELETE CASCADE,
    -- 重建索引會換切塊 id：歸類結果連帶刪除（文件同時被重設為 PENDING）
    chunk_id       UUID         NOT NULL REFERENCES document_chunk (id) ON DELETE CASCADE,
    -- 議題名稱（project_topic.name）或「其他」
    topic          VARCHAR(100) NOT NULL,
    -- Jev 的分布集中度
    confidence     DOUBLE PRECISION NOT NULL,
    -- 各議題機率（整份保存，之後可推多議題而不必重新呼叫）
    probabilities  JSONB        NOT NULL,
    -- 歸到「其他」或信心低於門檻：待人工覆核
    needs_review   BOOLEAN      NOT NULL,
    created_at     TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_chunk_topic UNIQUE (document_id, chunk_id)
);

CREATE INDEX ix_chunk_topic_review ON chunk_topic (document_id, needs_review);
