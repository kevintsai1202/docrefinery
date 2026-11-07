-- 執行期設定：介面上可調的參數（門檻、上限、開關）。取值順序：專案覆寫 → 全域值 → 設定檔預設。
-- 只存「被改過」的值；重設就刪除資料列，回到設定檔預設。金鑰與連線資訊不存這裡。

CREATE TABLE setting_value (
    id          UUID PRIMARY KEY,
    tenant_id   VARCHAR(64)  NOT NULL,
    -- NULL 為全域
    project_id  UUID REFERENCES project (id) ON DELETE CASCADE,
    key         VARCHAR(100) NOT NULL,
    value       TEXT         NOT NULL,
    updated_by  VARCHAR(100) NOT NULL,
    updated_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    -- NULLS NOT DISTINCT：全域（project_id 為 NULL）同一鍵也只能一筆（PostgreSQL 15+）
    CONSTRAINT uq_setting_value UNIQUE NULLS NOT DISTINCT (tenant_id, project_id, key)
);

-- 每次修改（含重設）一筆：舊值 → 新值（重設的新值為 NULL）
CREATE TABLE setting_audit (
    id          UUID PRIMARY KEY,
    tenant_id   VARCHAR(64)  NOT NULL,
    project_id  UUID,
    key         VARCHAR(100) NOT NULL,
    old_value   TEXT,
    new_value   TEXT,
    actor       VARCHAR(100) NOT NULL,
    changed_at  TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX ix_setting_audit_key ON setting_audit (tenant_id, key, changed_at DESC);
