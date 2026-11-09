-- 報告樣板（2026-11-10）：帶插槽的報告骨架（json-render spec＋每個元素的 hint／required）。
-- project_id 為 NULL 是全域樣板；專案可複製全域樣板改成自己的（同 key 時專案版本優先）。
-- builtin＝內建範本（啟動時由 api 的 prompts/report-templates.json 寫入／更新）。
CREATE TABLE report_template (
    id             UUID         PRIMARY KEY,
    project_id     UUID         REFERENCES project (id) ON DELETE CASCADE,
    key            VARCHAR(64)  NOT NULL,
    name           VARCHAR(128) NOT NULL,
    description    TEXT,
    -- {keywords:[], types:[], autoSelect:bool}
    match          JSONB        NOT NULL,
    spec           JSONB        NOT NULL,
    builtin        BOOLEAN      NOT NULL DEFAULT FALSE,
    schema_version INT          NOT NULL DEFAULT 1,
    updated_at     TIMESTAMPTZ  NOT NULL,
    CONSTRAINT uq_report_template UNIQUE NULLS NOT DISTINCT (project_id, key)
);
