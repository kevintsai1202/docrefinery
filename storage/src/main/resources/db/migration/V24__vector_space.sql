-- 向量空間（管理介面 3D 呈現）：專案內切塊向量以 UMAP 降到 3 維的座標。資料變動（切塊數或最後建立時間）時重算。
-- 切塊屬於解析結果（可跨專案共用），座標依專案各算一份。
CREATE TABLE chunk_projection (
    project_id UUID NOT NULL REFERENCES project (id) ON DELETE CASCADE,
    chunk_id   UUID NOT NULL REFERENCES document_chunk (id) ON DELETE CASCADE,
    x          REAL NOT NULL,
    y          REAL NOT NULL,
    z          REAL NOT NULL,
    PRIMARY KEY (project_id, chunk_id)
);

CREATE TABLE vector_space_build (
    project_id  UUID         PRIMARY KEY REFERENCES project (id) ON DELETE CASCADE,
    fingerprint VARCHAR(256) NOT NULL,
    built_at    TIMESTAMPTZ  NOT NULL,
    points      INT          NOT NULL
);
