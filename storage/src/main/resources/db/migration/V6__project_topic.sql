-- 專案的議題清單：建立專案時依領域取 AI 建議，使用者勾選、補充後儲存。
-- 切塊以 Jev Choice 歸類到這些議題（上限 254 個，保留一個給「其他」）。

CREATE TABLE project_topic (
    id           UUID PRIMARY KEY,
    project_id   UUID         NOT NULL REFERENCES project (id) ON DELETE CASCADE,
    name         VARCHAR(100) NOT NULL,
    description  TEXT,
    -- AI（採用 AI 建議）或 USER（使用者補充）
    source       VARCHAR(8)   NOT NULL,
    ordinal      INTEGER      NOT NULL,
    created_at   TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_project_topic_name UNIQUE (project_id, name),
    CONSTRAINT ck_project_topic_source CHECK (source IN ('AI', 'USER'))
);
