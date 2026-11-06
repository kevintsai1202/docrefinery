-- 專案（知識庫）與文件。
-- document：每次上傳一筆，上傳當下就有 id（對外 API、稽核、查詢一律用它）；
-- 解析結果 parsed_document 依內容共用（快取），由 document → parse_task.document_id 對到。

CREATE TABLE project (
    id          UUID PRIMARY KEY,
    tenant_id   VARCHAR(64)  NOT NULL,
    name        VARCHAR(200) NOT NULL,
    -- 領域代號（profiles/*.yaml 的 id），例如 gov-statistics；預設專案為 NULL
    domain      VARCHAR(64),
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_project_name UNIQUE (tenant_id, name)
);

-- 預設專案：上傳未指定專案時使用；固定 id 方便測試與回填
INSERT INTO project (id, tenant_id, name, domain, created_at)
VALUES ('00000000-0000-0000-0000-000000000001', 'default', '預設專案', NULL, now());

CREATE TABLE document (
    id             UUID PRIMARY KEY,
    tenant_id      VARCHAR(64)  NOT NULL,
    project_id     UUID         NOT NULL REFERENCES project (id),
    source_name    VARCHAR(512) NOT NULL,
    content_type   VARCHAR(255),
    size_bytes     BIGINT       NOT NULL,
    source_sha256  VARCHAR(64)  NOT NULL,
    -- 對應的解析任務（同內容進行中或快取命中時，多份文件共用同一任務）
    task_id        UUID         NOT NULL REFERENCES parse_task (id),
    created_at     TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX ix_document_project ON document (project_id, created_at);
CREATE INDEX ix_document_task ON document (task_id);

-- 回填：既有每個任務各對應一份文件（放在預設專案）
INSERT INTO document (id, tenant_id, project_id, source_name, content_type, size_bytes, source_sha256, task_id,
                      created_at)
SELECT gen_random_uuid(), tenant_id, '00000000-0000-0000-0000-000000000001', source_name, content_type, size_bytes,
       source_sha256, id, created_at
FROM parse_task;
