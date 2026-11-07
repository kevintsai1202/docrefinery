-- P2：續表系列、文件層 metadata、抽樣核對。

-- 續表系列表名：去掉「（續）」「（續完）」「（續2）」「continued」後的表名，同一張表跨頁的各段歸在一起
ALTER TABLE doc_table ADD COLUMN series_title TEXT;

-- 文件層 metadata（P2-2）：每份文件一筆，規則抽取；fields 記錄每個欄位的來源（RULE、之後的 LLM、人工）
CREATE TABLE document_metadata (
    document_id    UUID PRIMARY KEY REFERENCES document (id) ON DELETE CASCADE,
    title          TEXT,
    publisher      TEXT,
    publish_date   VARCHAR(32),
    -- 涵蓋期間：西元年或年月（「2024-10」）
    period         VARCHAR(16),
    -- 涵蓋地區：專案縣市維度的標準值（全國性報告為 NULL）
    region         VARCHAR(200),
    -- {欄位: {"source": "RULE", "evidence": "原文片段"}}
    fields         JSONB        NOT NULL,
    updated_at     TIMESTAMP WITH TIME ZONE NOT NULL
);

-- 抽樣核對（授課簡報 Q1）：以穩定位置（文件、區塊、列、欄＋原始文字）記錄，重新入庫後核對紀錄不會遺失
CREATE TABLE fact_check (
    id           UUID PRIMARY KEY,
    project_id   UUID         NOT NULL REFERENCES project (id) ON DELETE CASCADE,
    document_id  UUID         NOT NULL REFERENCES document (id) ON DELETE CASCADE,
    page_no      INTEGER      NOT NULL,
    block_id     VARCHAR(128) NOT NULL,
    row_no       INTEGER      NOT NULL,
    col_no       INTEGER      NOT NULL,
    raw          TEXT         NOT NULL,
    -- 抽樣當下的值與標籤（之後重新入庫仍可對照）
    value        NUMERIC,
    snapshot     JSONB        NOT NULL,
    -- PENDING（待核對）、OK、WRONG、UNSURE
    status       VARCHAR(16)  NOT NULL,
    corrected    TEXT,
    note         TEXT,
    checker      VARCHAR(100),
    sampled_at   TIMESTAMP WITH TIME ZONE NOT NULL,
    checked_at   TIMESTAMP WITH TIME ZONE,
    CONSTRAINT uq_fact_check UNIQUE (document_id, block_id, row_no, col_no)
);

CREATE INDEX ix_fact_check_project ON fact_check (project_id, status);
