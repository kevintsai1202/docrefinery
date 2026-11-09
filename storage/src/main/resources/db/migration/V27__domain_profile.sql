-- 自訂領域（2026-11-10）：設定頁新增的領域。內建領域仍是 profiles/*.yaml（不進這張表）。
-- base_domain：表格種類與維度範本沿用哪個領域（建專案時套用該領域的 domain-templates）；NULL＝不帶範本。
CREATE TABLE domain_profile (
    id          VARCHAR(64)  PRIMARY KEY,
    name        VARCHAR(128) NOT NULL,
    description TEXT,
    -- [{name, description}]
    seed_topics JSONB        NOT NULL DEFAULT '[]',
    base_domain VARCHAR(64),
    updated_at  TIMESTAMPTZ  NOT NULL
);
