package io.docrefinery.api.document;

import io.docrefinery.api.config.DocrefineryProperties;
import io.docrefinery.core.doc.UnifiedDoc;
import io.docrefinery.core.doc.UnifiedDocJson;
import io.docrefinery.core.markdown.MarkdownRenderer;
import io.docrefinery.core.storage.ObjectStore;
import io.docrefinery.core.doc.ParseIssue;
import io.docrefinery.storage.document.DocumentHeader;
import io.docrefinery.storage.document.DocumentRef;
import io.docrefinery.storage.document.DocumentRepository;
import io.docrefinery.storage.document.ParsedDocumentEntity;
import io.docrefinery.storage.document.ParsedDocumentRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.transaction.annotation.Transactional;

/**
 * 解析結果的檢視：摘要、Markdown、圖片。只讀，不改資料。對外以文件 id 存取，經 {@link #ref} 對到解析結果。
 * 人工檢視介面是靜態的線上檢視工具（{@code /viewer/index.html}），透過這些 API 取資料。
 */
@Service
public class DocumentViewService {

    /** 取圖 API 接受的檔名：p{頁碼}-{序號}.{副檔名}（與 ImageOffloader 的命名一致），擋掉路徑穿越與任意物件鍵。 */
    static final Pattern IMAGE_FILE = Pattern.compile("^p\\d{1,6}-\\d{1,4}\\.(png|jpg|webp|gif|tif|bin)$");

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private final ParsedDocumentRepository documents;
    /** 文件（上傳）→ 解析結果的對應。 */
    private final DocumentRepository uploads;
    private final ObjectStore store;
    private final DocrefineryProperties props;

    public DocumentViewService(ParsedDocumentRepository documents, DocumentRepository uploads, ObjectStore store,
            DocrefineryProperties props) {
        this.documents = documents;
        this.uploads = uploads;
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

    /** 文件 id → 解析結果的對應（同租戶）；文件不存在回 empty，尚未解析完成時 parsedDocumentId 為 null。 */
    @Transactional(readOnly = true)
    public Optional<DocumentRef> ref(UUID documentId) {
        return uploads.findRef(documentId, props.tenant());
    }

    /**
     * Markdown（圖片連結指向取圖 API）。
     *
     * @param parsedId   解析結果 id
     * @param documentId 文件 id（連結用）
     */
    @Transactional(readOnly = true)
    public Optional<String> markdown(UUID parsedId, UUID documentId) {
        return load(parsedId).map(doc -> MarkdownRenderer.render(doc, apiLinker(documentId)));
    }

    /**
     * 摘要（標頭資訊與解析問題）。
     *
     * @param parsedId   解析結果 id
     * @param documentId 文件 id
     */
    @Transactional(readOnly = true)
    public Optional<DocumentSummary> summary(UUID parsedId, UUID documentId) {
        return header(parsedId).map(h -> new DocumentSummary(documentId, h.id(), h.sourceName(), h.sourceSha256(),
                h.engine(), h.engineVersion(), h.schemaVersion(), h.pageCount(), parseIssues(h.issuesJson()),
                h.createdAt()));
    }

    /** 文件是否存在（同租戶）。 */
    @Transactional(readOnly = true)
    public boolean exists(UUID documentId) {
        return header(documentId).isPresent();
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
        return header(documentId)
                .flatMap(h -> store.get("images/" + h.sourceSha256() + "/" + fileName))
                .map(bytes -> new Image(bytes, contentTypeOf(fileName)));
    }

    /** 只讀標頭（不含 content）；摘要、存在檢查、取圖都用它。 */
    private Optional<DocumentHeader> header(UUID documentId) {
        return documents.findHeaderById(documentId).filter(h -> h.tenantId().equals(props.tenant()));
    }

    /** 解析問題 JSON 陣列 → ParseIssue 清單。 */
    private static List<ParseIssue> parseIssues(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        return MAPPER.readValue(json, new TypeReference<List<ParseIssue>>() { });
    }

    /** 載入整個實體（含 content），只有需要正文時才用。 */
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
