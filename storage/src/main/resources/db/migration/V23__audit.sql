-- 稽核（第一項：表內加總一致性）。程式找出「合計≠細項加總」，Jev 判斷原因，判斷不了的交人工覆核。
-- 以穩定位置（文件、區塊、方向、列、欄）識別，重跑時保留人工覆核結果；表格重新入庫刪除時連帶刪除。
CREATE TABLE audit_finding (
    id          UUID             PRIMARY KEY,
    project_id  UUID             NOT NULL REFERENCES project (id) ON DELETE CASCADE,
    document_id UUID             NOT NULL REFERENCES document (id) ON DELETE CASCADE,
    table_id    UUID             NOT NULL REFERENCES doc_table (id) ON DELETE CASCADE,
    block_id    VARCHAR(128)     NOT NULL,
    kind        VARCHAR(32)      NOT NULL,
    axis        VARCHAR(8)       NOT NULL,
    row_no      INT              NOT NULL,
    col_no      INT              NOT NULL,
    page_no     INT,
    detail      JSONB            NOT NULL,
    -- 原因：PARSE_ERROR／ROUNDING／SOURCE_AS_IS／NOT_A_SUM；null＝尚未判斷
    cause       VARCHAR(16),
    confidence  DOUBLE PRECISION,
    -- OPEN（待覆核）、AUTO_CLEARED（判斷為非錯誤）、CONFIRMED（確認是解析錯誤）、DISMISSED（人工排除）
    status      VARCHAR(16)      NOT NULL DEFAULT 'OPEN',
    note        TEXT,
    created_at  TIMESTAMPTZ      NOT NULL,
    reviewed_at TIMESTAMPTZ,
    CONSTRAINT uq_audit_finding UNIQUE (document_id, block_id, kind, axis, row_no, col_no)
);
CREATE INDEX ix_audit_finding_project ON audit_finding (project_id, status);

-- 稽核執行狀態：資料指紋不同時重跑
CREATE TABLE audit_run (
    project_id  UUID         PRIMARY KEY REFERENCES project (id) ON DELETE CASCADE,
    fingerprint VARCHAR(256) NOT NULL,
    ran_at      TIMESTAMPTZ  NOT NULL,
    tables      INT          NOT NULL,
    findings    INT          NOT NULL
);
