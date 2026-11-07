package io.docrefinery.storage.schema;

import java.time.Instant;

/**
 * 一筆定義修改紀錄。
 *
 * @param target   category:&lt;code&gt;、dimension:&lt;code&gt;、template
 * @param oldValue 修改前（JSON），新增時為 null
 * @param newValue 修改後（JSON），刪除時為 null
 */
public record SchemaAudit(String target, String oldValue, String newValue, String actor, Instant changedAt) {
}
