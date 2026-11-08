-- 表格摘要 JSON（2026-11-08）：每張表一份由程式從 table_fact 計算的重點（各欄的總計、同分組內的最高最低、期間、單位）。
-- 以原表的欄、列標籤為單位計算（不依賴 indicator／dimensions，合併表頭拆錯時仍忠實反映原表）。
-- 對齊完成後產生（需要 is_total）；JSON 內有 version，產生邏輯改版時自動重算。之後由 LLM 補 highlights。
ALTER TABLE doc_table ADD COLUMN summary JSONB;
