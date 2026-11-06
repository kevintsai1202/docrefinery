package io.docrefinery.llm.chat;

import java.time.Duration;
import java.util.Map;

/**
 * LLM 閘道設定。
 *
 * @param model           模型 ID，例如 muse-spark-1.3-contributor
 * @param reasoningEffort 各用途的推理強度（minimal／low／medium／high）；未列出的用途不帶此參數
 * @param timeout         單次呼叫逾時
 */
public record LlmSettings(String model, Map<ModelRole, String> reasoningEffort, Duration timeout) {
}
