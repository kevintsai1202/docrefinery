package io.docrefinery.api.intake;

import java.util.UUID;
import io.docrefinery.api.task.TaskTransactions;
import io.docrefinery.api.task.UploadOutcome;
import io.docrefinery.core.parse.ParseSource;
import io.docrefinery.core.parse.ParserAdapter;
import io.docrefinery.core.storage.ObjectStore;
import org.springframework.stereotype.Service;

/**
 * 上傳受理：原始檔存入物件儲存（以內容雜湊為鍵、已存在則略過），再登記解析任務。
 * 物件儲存寫入在資料庫交易之外。
 */
@Service
public class DocumentIntakeService {

    private final ObjectStore store;
    private final TaskTransactions tx;
    private final ParserAdapter parser;
    /** 執行期設定（大小上限每次上傳時讀取，可在設定頁調整）。 */
    private final io.docrefinery.api.settings.RuntimeSettings settings;

    public DocumentIntakeService(ObjectStore store, TaskTransactions tx, ParserAdapter parser,
                                 io.docrefinery.api.settings.RuntimeSettings settings) {
        this.store = store;
        this.tx = tx;
        this.parser = parser;
        this.settings = settings;
    }

    /**
     * 受理上傳。
     *
     * @param fileName    原始檔名
     * @param contentType MIME 類型
     * @param content     檔案內容
     * @param projectId   文件所屬專案
     * @throws IllegalArgumentException                    檔案為空
     * @throws UploadPolicy.UnsupportedUploadException 格式不支援或副檔名不符
     * @throws UploadPolicy.UploadTooLargeException    超過該格式上限
     */
    public UploadOutcome submit(String fileName, String contentType, byte[] content, UUID projectId) {
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("檔案內容為空");
        }
        String name = fileName == null || fileName.isBlank() ? "upload" : fileName;
        // 依內容判斷格式；存檔與任務一律用判斷出的 MIME，不採用用戶端的 Content-Type
        UploadPolicy policy = new UploadPolicy(settings.uploadLimit("upload.max-pdf-size"),
                settings.uploadLimit("upload.max-office-size"), settings.uploadLimit("upload.max-image-size"));
        UploadPolicy.Accepted accepted = policy.check(name, content);
        String sha256 = new ParseSource(name, content).sha256();
        String key = "sources/" + sha256;
        if (!store.exists(key)) {
            store.put(key, content, accepted.contentType());
        }
        return tx.registerUpload(name, accepted.contentType(), content.length, sha256, key, parser.engineName(),
                projectId);
    }
}
