package io.docrefinery.llm.audit;

/**
 * 稽核設定。
 *
 * @param tenant       租戶代號（M2b 點數上線前固定 default）
 * @param storeContent 是否在稽核紀錄存遮罩後的原文；預設 false，只存 SHA-256 與長度
 */
public record AuditSettings(String tenant, boolean storeContent) {
}
