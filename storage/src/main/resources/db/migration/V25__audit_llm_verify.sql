-- 稽核的 LLM 看原表確認（2026-11-10）：留待人工的發現，截表格圖給 LLM 逐格比對。
-- 與 Jev 的原因判斷（cause）分開保存，兩者都留作稽核紀錄。
ALTER TABLE audit_finding
    -- PARSE_ERROR（有建議修正）／SOURCE_AS_IS（原表如此）／UNSURE（看不清楚或驗證不過）
    ADD COLUMN llm_verdict    VARCHAR(16),
    ADD COLUMN llm_reason     TEXT,
    -- 建議修正：[{label, value, row, col}]；只是建議，人工按「採用修正」才寫回 table_fact
    ADD COLUMN llm_suggest    JSONB,
    ADD COLUMN llm_checked_at TIMESTAMPTZ;
