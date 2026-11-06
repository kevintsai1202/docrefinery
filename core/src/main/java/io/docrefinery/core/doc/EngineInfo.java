package io.docrefinery.core.doc;

/**
 * 產生此文件的解析引擎，供溯源與跨引擎品質比對。
 *
 * @param name    引擎名稱，例如 {@code docling-serve}、{@code mineru}
 * @param version 引擎版本，無法取得時為 null
 */
public record EngineInfo(String name, String version) {
}
