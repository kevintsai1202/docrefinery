package io.docrefinery.core.parse;

import io.docrefinery.core.doc.UnifiedDoc;

/**
 * 解析適配器：把某個解析引擎包成「輸入檔案、輸出 UnifiedDoc」的黑盒子。
 *
 * <p>介面放在 core，實作放在 adapters 模組；pipeline 等下游只相依介面，換引擎不必改下游程式。
 */
public interface ParserAdapter {

    /** 引擎名稱，與 {@link io.docrefinery.core.doc.EngineInfo#name()} 一致。 */
    String engineName();

    /**
     * 解析檔案。
     *
     * @param source  原始檔案
     * @param options 解析選項
     * @return 統一中繼資料
     * @throws ParserException 引擎回報失敗、逾時或回傳無法辨識的格式
     */
    UnifiedDoc parse(ParseSource source, ParseOptions options);
}
