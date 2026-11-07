-- M3 表格入庫：解析結果中的統計表正規化成「一格一筆」的事實，供 SQL 跨檔案彙總。
-- 以文件（一次上傳）為單位：分類規則來自文件所屬專案的領域設定，不同專案可能不同。

-- 文件的表格入庫狀態：PENDING → EXTRACTING（已領取，有租約）→ EXTRACTED／SKIPPED（領域沒有表格規則）／FAILED。
-- table_parsed_id 記錄入庫時用的解析結果；重新解析後與 parse_task.document_id 不同，會再次領取。
ALTER TABLE document
    ADD COLUMN table_status     VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    ADD COLUMN table_started_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN table_error      TEXT,
    ADD COLUMN table_parsed_id  UUID;

CREATE INDEX ix_document_table_status ON document (table_status);

-- 一個表格一筆：溯源（頁碼、區塊 id、bbox）、表名、單位、分類與驗證結果
CREATE TABLE doc_table (
    id               UUID PRIMARY KEY,
    document_id      UUID         NOT NULL REFERENCES document (id) ON DELETE CASCADE,
    parsed_id        UUID         NOT NULL,
    ordinal          INTEGER      NOT NULL,
    page_no          INTEGER      NOT NULL,
    block_id         VARCHAR(128) NOT NULL,
    bbox             JSONB,
    title            TEXT,
    unit             VARCHAR(64),
    -- 領域設定的表格類型代號；判斷不了為 NULL
    table_type       VARCHAR(64),
    -- RULE／JEV／NONE
    type_source      VARCHAR(8)   NOT NULL,
    type_confidence  DOUBLE PRECISION NOT NULL,
    header_rows      INTEGER      NOT NULL,
    label_cols       INTEGER      NOT NULL,
    fact_count       INTEGER      NOT NULL,
    invalid_count    INTEGER      NOT NULL,
    -- 表格層級的問題（缺列標籤、驗證未過的格數）
    issues           JSONB        NOT NULL,
    -- 分類不確定或有驗證問題：待人工確認
    needs_review     BOOLEAN      NOT NULL,
    created_at       TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_doc_table UNIQUE (document_id, ordinal)
);

CREATE INDEX ix_doc_table_type ON doc_table (table_type);

-- 一格一筆的事實（長格式）：列標籤路徑 × 欄標籤路徑 × 數值
CREATE TABLE table_fact (
    id          BIGSERIAL PRIMARY KEY,
    table_id    UUID         NOT NULL REFERENCES doc_table (id) ON DELETE CASCADE,
    document_id UUID         NOT NULL REFERENCES document (id) ON DELETE CASCADE,
    row_no      INTEGER      NOT NULL,
    col_no      INTEGER      NOT NULL,
    -- 列標籤路徑，上層分組在前，例如 ["性別","男性 (千人)"]
    row_labels  JSONB        NOT NULL,
    -- 欄標籤路徑，多層表頭由上而下
    col_labels  JSONB        NOT NULL,
    -- 西元年或 YYYY-MM
    period      VARCHAR(16),
    unit        VARCHAR(64),
    value       NUMERIC,
    raw         TEXT         NOT NULL,
    valid       BOOLEAN      NOT NULL,
    issue       VARCHAR(200)
);

CREATE INDEX ix_table_fact_table ON table_fact (table_id);
CREATE INDEX ix_table_fact_document ON table_fact (document_id);
CREATE INDEX ix_table_fact_period ON table_fact (period);

-- 通用查詢檢視：標籤攤平成文字，帶出文件、專案、領域與表格資訊。
-- 各領域的檢視（v_fact_<領域>）由應用程式啟動時依領域設定建立。
CREATE VIEW v_table_fact AS
SELECT f.id                                                              AS fact_id,
       d.project_id,
       p.domain,
       d.id                                                              AS document_id,
       d.source_name,
       d.source_sha256,
       t.id                                                              AS table_id,
       t.page_no,
       t.block_id,
       t.title,
       t.table_type,
       f.row_no,
       f.col_no,
       f.row_labels,
       f.col_labels,
       (SELECT string_agg(x, ' / ') FROM jsonb_array_elements_text(f.row_labels) AS x) AS row_label,
       (SELECT string_agg(x, ' / ') FROM jsonb_array_elements_text(f.col_labels) AS x) AS col_label,
       f.row_labels ->> 0                                                AS row_group,
       f.row_labels ->> (jsonb_array_length(f.row_labels) - 1)            AS row_item,
       f.period,
       f.unit,
       f.value,
       f.raw,
       f.valid,
       f.issue,
       t.needs_review
FROM table_fact f
         JOIN doc_table t ON t.id = f.table_id
         JOIN document d ON d.id = f.document_id
         JOIN project p ON p.id = d.project_id;
