-- 查詢的產出（2026-11-10）：一個查詢可以照不同範本（之後也有投影片、Word…）多產幾份。
-- 提問時勾選或結果頁「加產一份」寫入 QUEUED，背景工作在查詢結束後逐一產生。查詢本身自動產的那份仍在 query_run.outcome.report。
CREATE TABLE report_rendition (
    id           UUID         PRIMARY KEY,
    run_id       UUID         NOT NULL REFERENCES query_run (id) ON DELETE CASCADE,
    -- REPORT（網頁報告）；之後 DECK／DOCX／MARKDOWN／PPTX
    kind         VARCHAR(16)  NOT NULL,
    -- 範本代號；自由版型為 'free'
    template_key VARCHAR(64)  NOT NULL,
    -- 風格（投影片用，預留）
    theme        VARCHAR(32),
    -- QUEUED／RUNNING／DONE／FAILED
    status       VARCHAR(16)  NOT NULL,
    spec         JSONB,
    note         TEXT,
    created_at   TIMESTAMPTZ  NOT NULL,
    updated_at   TIMESTAMPTZ  NOT NULL,
    CONSTRAINT uq_report_rendition UNIQUE NULLS NOT DISTINCT (run_id, kind, template_key, theme)
);

CREATE INDEX ix_report_rendition_queue ON report_rendition (status, created_at);
