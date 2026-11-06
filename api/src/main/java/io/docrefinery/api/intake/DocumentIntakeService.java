package io.docrefinery.api.intake;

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

    public DocumentIntakeService(ObjectStore store, TaskTransactions tx, ParserAdapter parser) {
        this.store = store;
        this.tx = tx;
        this.parser = parser;
    }

    /**
     * 受理上傳。
     *
     * @param fileName    原始檔名
     * @param contentType MIME 類型
     * @param content     檔案內容
     * @throws IllegalArgumentException 檔案為空
     */
    public UploadOutcome submit(String fileName, String contentType, byte[] content) {
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("檔案內容為空");
        }
        String name = fileName == null || fileName.isBlank() ? "upload" : fileName;
        String sha256 = new ParseSource(name, content).sha256();
        String key = "sources/" + sha256;
        if (!store.exists(key)) {
            store.put(key, content, contentType);
        }
        return tx.registerUpload(name, contentType, content.length, sha256, key, parser.engineName());
    }
}
