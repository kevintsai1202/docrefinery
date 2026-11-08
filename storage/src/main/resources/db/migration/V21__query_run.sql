-- 查詢 agent 的執行紀錄（RAG 階段 4）：每次提問一筆 run，每個 action 一筆 step，畫面以 SSE 即時顯示。
CREATE TABLE query_run (
    id           UUID PRIMARY KEY,
    project_id   UUID         NOT NULL REFERENCES project (id) ON DELETE CASCADE,
    question     TEXT         NOT NULL,
    -- 使用者對反問的補充（{條件: 回答}）
    answers      JSONB        NOT NULL DEFAULT '{}'::jsonb,
    -- RUNNING／ANSWERED／CLARIFY（反問中）／FAILED
    status       VARCHAR(16)  NOT NULL,
    question_type VARCHAR(16),
    strategy     VARCHAR(64),
    -- 結果：回答與引用，或反問（題目、選項）
    outcome      JSONB,
    error        TEXT,
    created_at   TIMESTAMP WITH TIME ZONE NOT NULL,
    finished_at  TIMESTAMP WITH TIME ZONE
);

CREATE INDEX ix_query_run_project ON query_run (project_id, created_at DESC);

CREATE TABLE query_step (
    id           BIGSERIAL PRIMARY KEY,
    run_id       UUID         NOT NULL REFERENCES query_run (id) ON DELETE CASCADE,
    ordinal      INTEGER      NOT NULL,
    -- action 名稱（analyze、choose-strategy、retrieve、generate…）
    action       VARCHAR(64)  NOT NULL,
    label        VARCHAR(100) NOT NULL,
    -- RUNNING／DONE／FAILED／SKIPPED
    status       VARCHAR(16)  NOT NULL,
    -- 步驟成果（判斷結果、檢索 trace、token…）
    detail       JSONB        NOT NULL DEFAULT '{}'::jsonb,
    started_at   TIMESTAMP WITH TIME ZONE NOT NULL,
    finished_at  TIMESTAMP WITH TIME ZONE
);

CREATE INDEX ix_query_step_run ON query_step (run_id, ordinal);
