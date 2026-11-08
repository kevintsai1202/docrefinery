-- 輕量 GraphRAG（RAG 階段 5）：節點與邊全部由既有資料以 SQL 建出，不呼叫 LLM。
-- 節點：DOCUMENT、TABLE、CATEGORY（表格種類）、TOPIC（專案議題）、INDICATOR（指標）、REGION（地區維度值）、PERIOD（年度）。
-- 邊只到文件／表格層級；指標×地區×期間的數值查詢時才從 table_fact 取，不展開成邊。
CREATE TABLE graph_node (
    id         UUID         PRIMARY KEY,
    project_id UUID         NOT NULL REFERENCES project (id) ON DELETE CASCADE,
    kind       VARCHAR(16)  NOT NULL,
    key        VARCHAR(512) NOT NULL,
    label      TEXT         NOT NULL,
    props      JSONB        NOT NULL DEFAULT '{}'::jsonb,
    CONSTRAINT uq_graph_node UNIQUE (project_id, kind, key)
);
CREATE INDEX ix_graph_node_project_kind ON graph_node (project_id, kind);

CREATE TABLE graph_edge (
    project_id UUID             NOT NULL REFERENCES project (id) ON DELETE CASCADE,
    src        UUID             NOT NULL REFERENCES graph_node (id) ON DELETE CASCADE,
    dst        UUID             NOT NULL REFERENCES graph_node (id) ON DELETE CASCADE,
    kind       VARCHAR(32)      NOT NULL,
    weight     DOUBLE PRECISION NOT NULL DEFAULT 1,
    PRIMARY KEY (src, dst, kind)
);
CREATE INDEX ix_graph_edge_dst ON graph_edge (dst);
CREATE INDEX ix_graph_edge_project ON graph_edge (project_id);

-- 建圖狀態：資料指紋不同時重建
CREATE TABLE graph_build (
    project_id  UUID         PRIMARY KEY REFERENCES project (id) ON DELETE CASCADE,
    fingerprint VARCHAR(256) NOT NULL,
    built_at    TIMESTAMPTZ  NOT NULL,
    nodes       INTEGER      NOT NULL,
    edges       INTEGER      NOT NULL
);
