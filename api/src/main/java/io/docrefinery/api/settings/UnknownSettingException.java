package io.docrefinery.api.settings;

/**
 * 沒有這個設定鍵，回 404。
 */
public class UnknownSettingException extends IllegalArgumentException {
    public UnknownSettingException(String key) {
        super("沒有這個設定：" + key);
    }
}
