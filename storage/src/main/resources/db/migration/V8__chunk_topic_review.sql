-- 切塊議題的人工改判：保留 AI 原判，記錄覆核者與時間。
-- 人工結果不會被自動歸類蓋掉；只有專案議題改變（整批重設）或重建索引（切塊換掉）時才會清除。

ALTER TABLE chunk_topic
    ADD COLUMN ai_topic     VARCHAR(100),
    ADD COLUMN reviewed_by  VARCHAR(100),
    ADD COLUMN reviewed_at  TIMESTAMP WITH TIME ZONE;

UPDATE chunk_topic SET ai_topic = topic;
ALTER TABLE chunk_topic ALTER COLUMN ai_topic SET NOT NULL;
