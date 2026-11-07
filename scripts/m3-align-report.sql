-- M3 階段 B 對齊驗收：表格種類、維度涵蓋率、對不到的標籤。
-- 用法（PowerShell 7，專案根目錄）：
--   Get-Content scripts/m3-align-report.sql | docker exec -i docrefinery-postgres-1 psql -U docrefinery -d docrefinery -v project="'<專案 id>'" | Tee-Object logs/m3-align-report.txt

-- 1. 各文件對齊狀態
SELECT source_name, table_status, align_status, align_error FROM document
WHERE project_id = :project ORDER BY created_at;

-- 2. 表格種類：來源分布
SELECT coalesce(t.category_code, '（未分類）') AS category, t.category_source, count(*) AS tables
FROM doc_table t JOIN document d ON d.id = t.document_id
WHERE d.project_id = :project GROUP BY 1, 2 ORDER BY 1, 2;

-- 3. 每份報告的種類（看同一份報告是否歸在一起）
SELECT d.source_name, string_agg(DISTINCT coalesce(t.category_code, '-') || ':' || t.category_source, '、') AS categories
FROM doc_table t JOIN document d ON d.id = t.document_id
WHERE d.project_id = :project GROUP BY 1 ORDER BY 1;

-- 4. 事實的維度涵蓋率（通過驗證、非彙總格）
SELECT count(*) AS facts,
       round(100.0 * count(*) FILTER (WHERE dimensions <> '{}') / count(*), 1) AS "有任一維度%",
       round(100.0 * count(*) FILTER (WHERE dimensions ? 'sex') / count(*), 1) AS "性別%",
       round(100.0 * count(*) FILTER (WHERE dimensions ? 'age_group') / count(*), 1) AS "年齡組%",
       round(100.0 * count(*) FILTER (WHERE dimensions ? 'education') / count(*), 1) AS "教育程度%",
       round(100.0 * count(*) FILTER (WHERE dimensions ? 'region') / count(*), 1) AS "縣市%",
       round(100.0 * count(*) FILTER (WHERE dimensions ? 'industry') / count(*), 1) AS "行業%"
FROM v_table_fact WHERE project_id = :project AND valid AND NOT is_total;

-- 5. 彙總格與單位換算
SELECT count(*) FILTER (WHERE is_total) AS total_cells,
       count(*) FILTER (WHERE std_unit IS DISTINCT FROM unit) AS converted_cells
FROM v_table_fact WHERE project_id = :project;

-- 6. 對不到的標籤前 30 名
SELECT normalized_label, occurrences, group_label, raw_samples ->> 0 AS sample
FROM alignment_candidate WHERE project_id = :project AND status = 'PENDING'
ORDER BY occurrences DESC LIMIT 30;
