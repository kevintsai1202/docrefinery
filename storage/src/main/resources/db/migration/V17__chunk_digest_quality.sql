-- 章節與文件摘要的品質檢查（Jev）：support＝摘要的數字與敘述有原文依據的機率，coverage＝涵蓋原文主要結論的機率。
-- NULL 表示尚未檢查（V16 補做的摘要由 worker 之後只呼叫 Jev 補檢查）；原文很短、直接用原文當摘要的章節記 1。
ALTER TABLE chunk_digest
    ADD COLUMN support      DOUBLE PRECISION,
    ADD COLUMN coverage     DOUBLE PRECISION,
    -- 重寫後仍低於門檻：保留並標記待審（檢索時降權或改送原文）
    ADD COLUMN needs_review BOOLEAN NOT NULL DEFAULT FALSE,
    -- 是否因品質不合格而重寫過
    ADD COLUMN rewritten    BOOLEAN NOT NULL DEFAULT FALSE;
