package io.docrefinery.core.parse;

/**
 * 解析失敗：引擎錯誤、逾時、或回傳格式無法辨識。任務狀態機據此決定重試或標記失敗。
 */
public class ParserException extends RuntimeException {

    /** 發生錯誤的引擎名稱。 */
    private final String engine;

    public ParserException(String engine, String message) {
        super("[" + engine + "] " + message);
        this.engine = engine;
    }

    public ParserException(String engine, String message, Throwable cause) {
        super("[" + engine + "] " + message, cause);
        this.engine = engine;
    }

    public String engine() {
        return engine;
    }
}
