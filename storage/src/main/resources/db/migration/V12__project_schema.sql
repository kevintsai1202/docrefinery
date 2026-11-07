-- 專案的表格種類與維度（M3 階段 A，規格見 docs/plans/2026-11-07-M3-表格種類與維度.md）。
-- 建專案時從領域範本複製，之後各專案自行調整。以 (project_id, code) 為穩定鍵 upsert，保留 id：
-- 之後的 doc_table.category_id 與 table_fact.dimensions（以維度代碼＋標準值記錄）會參照它們。

-- 表格種類：例如「人力運用」「職類別薪資」「家庭收支」
CREATE TABLE project_table_category (
    id                  UUID PRIMARY KEY,
    project_id          UUID         NOT NULL REFERENCES project (id) ON DELETE CASCADE,
    -- 穩定代碼（英數與連字號），名稱可改、代碼不變
    code                VARCHAR(64)  NOT NULL,
    name                VARCHAR(100) NOT NULL,
    description         TEXT,
    -- 表名或標籤含這些關鍵字即歸到此種類（規則優先，判不了再交給 Jev）
    keywords            JSONB        NOT NULL,
    -- 這類表格預期會有的維度代碼，例如 ["sex","age_group"]
    expected_dimensions JSONB        NOT NULL,
    ordinal             INTEGER      NOT NULL,
    -- TEMPLATE（範本複製）、USER（手動新增）、AI（AI 建議）
    source              VARCHAR(16)  NOT NULL,
    updated_at          TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_project_table_category UNIQUE (project_id, code)
);

-- 維度（屬性）：例如縣市、性別、年齡組、教育程度。期間不在此表（事實上已正規化為西元年或年月）。
CREATE TABLE project_dimension (
    id          UUID PRIMARY KEY,
    project_id  UUID         NOT NULL REFERENCES project (id) ON DELETE CASCADE,
    code        VARCHAR(64)  NOT NULL,
    name        VARCHAR(100) NOT NULL,
    description TEXT,
    -- 必填維度：表格缺少時標待審（例如縣市層級的報告一定要有縣市）
    required    BOOLEAN      NOT NULL,
    ordinal     INTEGER      NOT NULL,
    source      VARCHAR(16)  NOT NULL,
    updated_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_project_dimension UNIQUE (project_id, code)
);

-- 維度的標準值與同義詞（正規化對照表）
CREATE TABLE project_dimension_value (
    id            UUID PRIMARY KEY,
    dimension_id  UUID         NOT NULL REFERENCES project_dimension (id) ON DELETE CASCADE,
    -- 標準值，例如「臺北市」
    value         VARCHAR(200) NOT NULL,
    -- 同義詞，例如 ["台北市","北市"]
    synonyms      JSONB        NOT NULL,
    -- 上層值（行政區 → 縣市），沒有為 NULL
    parent_value  VARCHAR(200),
    -- 生效期間（改制用）：臺北縣 valid_to 2010-12-24、replaced_by 新北市
    valid_from    DATE,
    valid_to      DATE,
    replaced_by   VARCHAR(200),
    ordinal       INTEGER      NOT NULL,
    -- BUILTIN（範本）、USER（手動）、JEV（候選經人工確認）、OPEN_DATA（公開資料更新）
    source        VARCHAR(16)  NOT NULL,
    CONSTRAINT uq_project_dimension_value UNIQUE (dimension_id, value)
);

-- 定義的修改紀錄（與 setting_audit 同一形狀：誰、何時、改前改後）
CREATE TABLE project_schema_audit (
    id          UUID PRIMARY KEY,
    project_id  UUID         NOT NULL REFERENCES project (id) ON DELETE CASCADE,
    -- category:<code>、dimension:<code>、template
    target      VARCHAR(100) NOT NULL,
    old_value   JSONB,
    new_value   JSONB,
    actor       VARCHAR(100) NOT NULL,
    changed_at  TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX ix_project_schema_audit ON project_schema_audit (project_id, changed_at DESC);
