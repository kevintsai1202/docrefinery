package io.docrefinery.core.doc;

/**
 * 解析引擎回報的非致命問題（例如 Docling 的 partial_success 中個別頁面或元件失敗）。
 * 文件仍可使用，但溯源與稽核需要知道哪些部分可能不完整。
 *
 * @param component 出問題的引擎元件，例如 {@code pipeline/table_structure}；引擎未提供時為 null
 * @param message   引擎給的錯誤訊息
 * @param pageNo    問題所在頁碼（1 起）；屬於整份文件的問題或引擎未提供時為 null
 */
public record ParseIssue(String component, String message, Integer pageNo) {
}
