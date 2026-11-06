package io.docrefinery.core.storage;

/**
 * 物件儲存操作失敗（連線、權限、服務錯誤）。物件不存在不算失敗，以 empty / false 表示。
 */
public class ObjectStoreException extends RuntimeException {

    public ObjectStoreException(String message, Throwable cause) {
        super(message, cause);
    }
}
