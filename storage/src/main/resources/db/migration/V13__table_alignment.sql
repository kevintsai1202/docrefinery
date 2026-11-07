-- M3 階段 B：表格歸種類、標籤對齊維度、單位換算、待確認標籤。
-- 對齊是獨立步驟（讀已入庫的事實），定義或字典修改後只要重設 align_status 即可重跑，不必重新抽表格。

-- 文件的對齊狀態：PENDING → ALIGNING → ALIGNED／FAILED；表格入庫（EXTRACTED）後才領取
ALTER TABLE document
    ADD COLUMN align_status     VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    ADD COLUMN align_started_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN align_error      TEXT;

CREATE INDEX ix_document_align_status ON document (align_status);

-- 表格種類（專案定義的代碼，不設外鍵：代碼穩定、種類刪除後保留歷史值）
ALTER TABLE doc_table
    ADD COLUMN category_code       VARCHAR(64),
    -- RULE（關鍵字）、DOCUMENT（沿用同文件多數表格的種類）、JEV、NONE
    ADD COLUMN category_source     VARCHAR(16),
    ADD COLUMN category_confidence DOUBLE PRECISION,
    -- 對齊產生的待審原因（缺少預期維度、種類不確定）
    ADD COLUMN align_issues        JSONB NOT NULL DEFAULT '[]';

-- 事實的維度：{維度代碼: 標準值}；改制前的值另存 <代碼>_published
ALTER TABLE table_fact
    ADD COLUMN dimensions JSONB   NOT NULL DEFAULT '{}',
    -- 總計／合計／平均等彙總列或欄（不是維度值）
    ADD COLUMN is_total   BOOLEAN NOT NULL DEFAULT FALSE,
    -- 依單位倍率換算（千人 → 人 ×1000）；沒有對應倍率時與原值相同
    ADD COLUMN std_value  NUMERIC,
    ADD COLUMN std_unit   VARCHAR(64);

CREATE INDEX ix_table_fact_dimensions ON table_fact USING GIN (dimensions);

-- 對不到維度值的標籤（專案層級彙總）：操作人員指定對應後寫回字典的同義詞；之後也是 AI 協助定義的輸入
CREATE TABLE alignment_candidate (
    id               UUID PRIMARY KEY,
    project_id       UUID         NOT NULL REFERENCES project (id) ON DELETE CASCADE,
    -- 正規化後的標籤（去空白、全形轉半形、去括號單位與英文）
    normalized_label VARCHAR(200) NOT NULL,
    -- 原始寫法樣本
    raw_samples      JSONB        NOT NULL,
    -- 所在的分組標籤（例如「年齡」），提示可能屬於哪個維度
    group_label      VARCHAR(200),
    occurrences      INTEGER      NOT NULL,
    -- 建議（人工或 Jev）：維度代碼與標準值
    dimension_code   VARCHAR(64),
    suggested_value  VARCHAR(200),
    -- PENDING、ACCEPTED（已寫回字典）、IGNORED（不是維度值，例如指標名稱）
    status           VARCHAR(16)  NOT NULL,
    updated_at       TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_alignment_candidate UNIQUE (project_id, normalized_label)
);

-- 重建通用檢視（新增欄位不能用 CREATE OR REPLACE 插在中間）；領域檢視由應用程式啟動時重建
DROP VIEW v_table_fact CASCADE;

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
       t.category_code,
       f.row_no,
       f.col_no,
       f.row_labels,
       f.col_labels,
       (SELECT string_agg(x, ' / ') FROM jsonb_array_elements_text(f.row_labels) AS x) AS row_label,
       (SELECT string_agg(x, ' / ') FROM jsonb_array_elements_text(f.col_labels) AS x) AS col_label,
       f.row_labels ->> 0                                                AS row_group,
       f.row_labels ->> (jsonb_array_length(f.row_labels) - 1)            AS row_item,
       f.dimensions,
       f.is_total,
       f.period,
       f.unit,
       f.value,
       f.std_value,
       f.std_unit,
       f.raw,
       f.valid,
       f.issue,
       t.needs_review
FROM table_fact f
         JOIN doc_table t ON t.id = f.table_id
         JOIN document d ON d.id = f.document_id
         JOIN project p ON p.id = d.project_id;
