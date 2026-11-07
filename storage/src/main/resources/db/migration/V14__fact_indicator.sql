-- 事實的指標名稱（對齊時產生）：列／欄標籤中不是維度值、彙總、期間或單位的部分，依路徑順序以「 / 」串接。
-- 彙總查詢一律依指標與標準單位分組，避免把不同指標（勞動力、失業率）加在一起。
ALTER TABLE table_fact ADD COLUMN indicator TEXT;

CREATE INDEX ix_table_fact_indicator ON table_fact (indicator);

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
       f.indicator,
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
