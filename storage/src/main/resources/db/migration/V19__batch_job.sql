-- 批次任務（2026-11-08）：多份文件的批量操作（重新摘要、重新對齊…）。
-- 進度不由 worker 回報，而是由各文件該階段的狀態推導；這裡只記「哪些文件、哪個階段、何時開始」。
CREATE TABLE batch_job (
    id            UUID PRIMARY KEY,
    project_id    UUID         NOT NULL REFERENCES project (id) ON DELETE CASCADE,
    -- REDIGEST／REALIGN
    kind          VARCHAR(32)  NOT NULL,
    -- 推導進度用的階段：digest／align
    stage         VARCHAR(32)  NOT NULL,
    label         VARCHAR(200) NOT NULL,
    -- document.id 陣列（畫面以文件為單位；摘要階段再對應到共用的解析結果）
    document_ids  JSONB        NOT NULL,
    -- 建立時因正在處理而略過的文件數
    skipped       INTEGER      NOT NULL DEFAULT 0,
    created_by    VARCHAR(100),
    created_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    -- 全部文件都結束（完成或失敗）時寫入一次，之後不再清除（之後重建索引不會讓批次「重開」）
    finished_at   TIMESTAMP WITH TIME ZONE
);

CREATE INDEX ix_batch_job_project ON batch_job (project_id, created_at DESC);
