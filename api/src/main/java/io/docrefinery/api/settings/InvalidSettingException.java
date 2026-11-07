package io.docrefinery.api.settings;

/**
 * 設定值不合法（型別、範圍、範圍層級），回 400。
 */
public class InvalidSettingException extends IllegalArgumentException {
    public InvalidSettingException(String message) {
        super(message);
    }
}
