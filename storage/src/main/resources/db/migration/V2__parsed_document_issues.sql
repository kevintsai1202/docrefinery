-- 解析問題獨立成產生欄位：寫入時由資料庫從 content 取出一次，
-- 讀摘要時只讀這一欄，不必讀出整份（可能數 MB 的）UnifiedDoc JSON。
-- GENERATED ... STORED 加欄位時會重寫整張表，既有資料自動補值；之後永遠與 content 一致。
ALTER TABLE parsed_document
    ADD COLUMN issues JSONB GENERATED ALWAYS AS (COALESCE(content -> 'issues', '[]'::jsonb)) STORED;
