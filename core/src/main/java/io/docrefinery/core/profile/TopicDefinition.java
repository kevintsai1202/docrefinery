package io.docrefinery.core.profile;

/**
 * 議題定義：切塊歸類（Jev Choice）的一個選項。
 *
 * @param name        議題名稱（同一清單內唯一）
 * @param description 說明，作為 Jev 判斷依據，可為 null
 */
public record TopicDefinition(String name, String description) {
}
