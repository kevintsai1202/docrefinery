package io.docrefinery.api.document;

import io.docrefinery.api.config.DocrefineryProperties;
import io.docrefinery.core.doc.UnifiedDoc;
import io.docrefinery.core.doc.UnifiedDocJson;
import io.docrefinery.core.markdown.MarkdownRenderer;
import io.docrefinery.core.storage.ObjectStore;
import io.docrefinery.storage.document.ParsedDocumentEntity;
import io.docrefinery.storage.document.ParsedDocumentRepository;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 解析結果的檢視：摘要、Markdown、圖片。只讀，不改資料。
 * 人工檢視介面是靜態的線上檢視工具（{@code /viewer/index.html}），透過這些 API 取資料。
 */
@Service
public class DocumentViewService {

    /** 取圖 API 接受的檔名：p{頁碼}-{序號}.{副檔名}（與 ImageOffloader 的命名一致），擋掉路徑穿越與任意物件鍵。 */
    static final Pattern IMAGE_FILE = Pattern.compile("^p\\d{1,6}-\\d{1,4}\\.(png|jpg|webp|gif|tif|bin)$");

    private final ParsedDocumentRepository documents;
    private final ObjectStore store;
    private final DocrefineryProperties props;

    public DocumentViewService(ParsedDocumentRepository documents, ObjectStore store, DocrefineryProperties props) {
        this.documents = documents;
        this.store = store;
        this.props = props;
    }

    /** 圖片內容與 MIME。 */
    public record Image(byte[] content, String contentType) {
    }

    /** 檔名不符規則。 */
    public static class InvalidImageNameException extends IllegalArgumentException {
        public InvalidImageNameException(String fileName) {
            super("圖片檔名不合法：" + fileName);
        }
    }

    /** Markdown（圖片連結指向取圖 API）。 */
    @Transactional(readOnly = true)
    public Optional<String> markdown(UUID documentId) {
        return load(documentId).map(doc -> MarkdownRenderer.render(doc, apiLinker(documentId)));
    }

    /** 摘要（標頭資訊與解析問題）。 */
    @Transactional(readOnly = true)
    public Optional<DocumentSummary> summary(UUID documentId) {
        return entity(documentId).map(d -> new DocumentSummary(d.getId(), d.getSourceName(), d.getSourceSha256(),
                d.getEngine(), d.getEngineVersion(), d.getSchemaVersion(), d.getPageCount(),
                UnifiedDocJson.read(d.getContent()).issues(), d.getCreatedAt()));
    }

    /** 文件是否存在（同租戶）。 */
    @Transactional(readOnly = true)
    public boolean exists(UUID documentId) {
        return entity(documentId).isPresent();
    }

    /**
     * 取文件的某張圖。物件鍵由文件自己的雜湊組成，不採用用戶端傳入的路徑。
     *
     * <p>不加交易：讀物件儲存是外部 I/O，不應佔用資料庫連線（findById 本身自帶交易）。
     *
     * @throws InvalidImageNameException 檔名不符 {@link #IMAGE_FILE}
     */
    public Optional<Image> image(UUID documentId, String fileName) {
        if (fileName == null || !IMAGE_FILE.matcher(fileName).matches()) {
            throw new InvalidImageNameException(fileName);
        }
        return entity(documentId)
                .flatMap(d -> store.get("images/" + d.getSourceSha256() + "/" + fileName))
                .map(bytes -> new Image(bytes, contentTypeOf(fileName)));
    }

    private Optional<ParsedDocumentEntity> entity(UUID documentId) {
        return documents.findById(documentId).filter(d -> d.getTenantId().equals(props.tenant()));
    }

    private Optional<UnifiedDoc> load(UUID documentId) {
        return entity(documentId).map(d -> UnifiedDocJson.read(d.getContent()));
    }

    /** 圖片連結改指向取圖 API（物件鍵最後一段即檔名）。 */
    private static MarkdownRenderer.ImageLinker apiLinker(UUID documentId) {
        return image -> {
            String ref = image.sourceRef();
            if (ref == null || ref.isBlank()) {
                return "";
            }
            return "/api/v1/documents/" + documentId + "/images/" + ref.substring(ref.lastIndexOf('/') + 1);
        };
    }

    private static String contentTypeOf(String fileName) {
        String ext = fileName.substring(fileName.lastIndexOf('.') + 1);
        return switch (ext) {
            case "png" -> "image/png";
            case "jpg" -> "image/jpeg";
            case "webp" -> "image/webp";
            case "gif" -> "image/gif";
            case "tif" -> "image/tiff";
            default -> "application/octet-stream";
        };
    }
}
