package io.docrefinery.core.storage;

import java.util.Optional;

/**
 * 物件儲存抽象（原始檔、裁切圖片等二進位內容）。
 *
 * <p>實作放在 storage 模組（S3 API）；下游只相依此介面，換儲存服務（RustFS、AWS S3、R2…）不必改程式。
 * 物件鍵一律用 {@code /} 分隔的相對路徑，例如 {@code sources/<sha256>}。
 */
public interface ObjectStore {

    /**
     * 寫入物件；同鍵已存在時覆寫。
     *
     * @param key         物件鍵
     * @param content     內容
     * @param contentType MIME 類型，未知可為 null
     */
    void put(String key, byte[] content, String contentType);

    /** 讀取物件；不存在時回傳 empty。 */
    Optional<byte[]> get(String key);

    /** 物件是否存在。 */
    boolean exists(String key);
}
