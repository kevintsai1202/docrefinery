package io.docrefinery.api.document;

import io.docrefinery.api.config.DocrefineryProperties;
import io.docrefinery.core.doc.Block;
import io.docrefinery.core.doc.ImageBlock;
import io.docrefinery.core.doc.Page;
import io.docrefinery.core.doc.TableBlock;
import io.docrefinery.core.doc.TableCell;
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
import java.util.ArrayList;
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

    /**
     * 文件內的圖片附件摘要（供檢視器「附件清單」使用）。
     *
     * @param documentId             所屬文件 id
     * @param sourceName             所屬文件檔名
     * @param pageNo                 所在頁碼（1 起）
     * @param blockId                引擎原始區塊 id
     * @param fileName               圖片檔名（例如 p1-1.png）
     * @param imageUrl               取圖 API 網址
     * @param caption                圖說
     * @param innerTexts             圖內辨識文字清單
     * @param pictureClass           圖片分類代號（例如 bar_chart、line_chart）
     * @param pictureClassConfidence 圖片分類信心分數
     * @param furniture              是否為頁首頁尾裝飾圖
     */
    public record ImageAttachment(
            UUID documentId,
            String sourceName,
            int pageNo,
            String blockId,
            String fileName,
            String imageUrl,
            String caption,
            List<String> innerTexts,
            String pictureClass,
            Double pictureClassConfidence,
            boolean furniture) {
    }

    /**
     * 文件內的原始表格區塊預覽（供檢視器對照原始二維表格結構）。
     *
     * @param documentId 所屬文件 id
     * @param sourceName 所屬文件檔名
     * @param pageNo     所在頁碼（1 起）
     * @param blockId    引擎原始區塊 id
     * @param caption    表格標題（表名）
     * @param numRows    列數
     * @param numCols    欄數
     * @param grid       展開後的二維字串陣列
     * @param cells      原始儲存格清單（含跨列/跨欄資訊）
     */
    public record RawTableAttachment(
            UUID documentId,
            String sourceName,
            int pageNo,
            String blockId,
            String caption,
            int numRows,
            int numCols,
            String[][] grid,
            List<TableCell> cells) {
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
     * 抽取單一解析結果中的所有圖片附件（預設略過頁首頁尾裝飾圖與無有效圖片連結的佔位區塊）。
     *
     * @param parsedId   解析結果 id
     * @param documentId 文件 id（供產生取圖網址）
     * @param sourceName 原始檔名
     * @return 圖片附件清單
     */
    @Transactional(readOnly = true)
    public List<ImageAttachment> images(UUID parsedId, UUID documentId, String sourceName) {
        Optional<UnifiedDoc> docOpt = load(parsedId);
        if (docOpt.isEmpty()) {
            return List.of();
        }
        UnifiedDoc doc = docOpt.get();
        String docName = (sourceName != null && !sourceName.isBlank()) ? sourceName : doc.sourceName();
        List<ImageAttachment> result = new ArrayList<>();
        for (Page page : doc.pages()) {
            for (Block block : page.blocks()) {
                if (block instanceof ImageBlock img && !img.furniture()) {
                    String ref = img.sourceRef();
                    String fileName = (ref != null && !ref.isBlank())
                            ? ref.substring(ref.lastIndexOf('/') + 1)
                            : null;
                    String imageUrl = null;
                    if (fileName != null && IMAGE_FILE.matcher(fileName).matches()) {
                        imageUrl = "/api/v1/documents/" + documentId + "/images/" + fileName;
                    } else if (img.dataBase64() != null && !img.dataBase64().isBlank()) {
                        String mime = (img.mimeType() != null && !img.mimeType().isBlank())
                                ? img.mimeType()
                                : "image/png";
                        imageUrl = "data:" + mime + ";base64," + img.dataBase64();
                    }
                    if (imageUrl != null) {
                        result.add(new ImageAttachment(
                                documentId,
                                docName,
                                img.pageNo(),
                                img.id(),
                                fileName != null ? fileName : img.id(),
                                imageUrl,
                                img.caption(),
                                img.innerTexts(),
                                img.pictureClass(),
                                img.pictureClassConfidence(),
                                img.furniture()));
                    }
                }
            }
        }
        return result;
    }

    /**
     * 抽取單一解析結果中的所有原始表格區塊（供無領域規則或對照原始二維表格時檢視）。
     *
     * @param parsedId   解析結果 id
     * @param documentId 文件 id
     * @param sourceName 原始檔名
     * @return 原始表格區塊清單
     */
    @Transactional(readOnly = true)
    public List<RawTableAttachment> rawTables(UUID parsedId, UUID documentId, String sourceName) {
        Optional<UnifiedDoc> docOpt = load(parsedId);
        if (docOpt.isEmpty()) {
            return List.of();
        }
        UnifiedDoc doc = docOpt.get();
        String docName = (sourceName != null && !sourceName.isBlank()) ? sourceName : doc.sourceName();
        List<RawTableAttachment> result = new ArrayList<>();
        for (Page page : doc.pages()) {
            for (Block block : page.blocks()) {
                if (block instanceof TableBlock tb && !tb.furniture()) {
                    result.add(new RawTableAttachment(
                            documentId,
                            docName,
                            tb.pageNo(),
                            tb.id(),
                            tb.caption(),
                            tb.numRows(),
                            tb.numCols(),
                            tb.grid(),
                            tb.cells()));
                }
            }
        }
        return result;
    }

    /**
     * 依解析結果 id、頁碼與區塊 id 取得原始表格區塊（供表格編輯器呈現原始二維網格對照）。
     *
     * @param parsedId   解析結果 id
     * @param documentId 文件 id
     * @param sourceName 原始檔名
     * @param pageNo     頁碼
     * @param blockId    區塊 id
     * @return 匹配的原始表格區塊，找不到時回傳 empty
     */
    @Transactional(readOnly = true)
    public Optional<RawTableAttachment> findRawTable(UUID parsedId, UUID documentId, String sourceName,
                                                     int pageNo, String blockId) {
        return rawTables(parsedId, documentId, sourceName).stream()
                .filter(tb -> tb.pageNo() == pageNo && tb.blockId().equals(blockId))
                .findFirst();
    }

    /**
     * 人工修正原始二維表格（TableBlock）的儲存格內容與標題，並回寫至 parsed_document.content。
     *
     * @param parsedId   解析結果 id
     * @param documentId 文件 id
     * @param sourceName 原始檔名
     * @param pageNo     表格所在頁碼（1 起）
     * @param blockId    表格區塊 id
     * @param newCaption 修正後的表格標題（可為 null）
     * @param newGrid    修正後的二維字串陣列
     * @return 更新後的原始表格區塊，若找不到則回傳 empty
     */
    @Transactional
    public Optional<RawTableAttachment> updateRawTableGrid(UUID parsedId, UUID documentId, String sourceName,
                                                           int pageNo, String blockId, String newCaption,
                                                           List<List<String>> newGrid) {
        Optional<ParsedDocumentEntity> entityOpt = entity(parsedId);
        if (entityOpt.isEmpty() || newGrid == null || newGrid.isEmpty()) {
            return Optional.empty();
        }
        ParsedDocumentEntity entity = entityOpt.get();
        UnifiedDoc doc = UnifiedDocJson.read(entity.getContent());
        int numRows = newGrid.size();
        int numCols = newGrid.stream().mapToInt(List::size).max().orElse(0);
        if (numCols == 0) {
            return Optional.empty();
        }

        boolean found = false;
        List<Page> updatedPages = new ArrayList<>();
        for (Page page : doc.pages()) {
            if (page.pageNo() != pageNo) {
                updatedPages.add(page);
                continue;
            }
            List<Block> updatedBlocks = new ArrayList<>();
            for (Block block : page.blocks()) {
                if (block instanceof TableBlock tb && tb.id().equals(blockId)) {
                    found = true;
                    List<TableCell> newCells = new ArrayList<>();
                    for (int r = 0; r < numRows; r++) {
                        List<String> rowList = newGrid.get(r);
                        for (int c = 0; c < numCols; c++) {
                            String text = (c < rowList.size() && rowList.get(c) != null) ? rowList.get(c) : "";
                            newCells.add(new TableCell(r, c, 1, 1, text, r == 0, c == 0));
                        }
                    }
                    String caption = (newCaption != null && !newCaption.isBlank()) ? newCaption.strip() : tb.caption();
                    updatedBlocks.add(new TableBlock(
                            tb.id(), tb.pageNo(), tb.bbox(), tb.furniture(),
                            numRows, numCols, newCells, caption, null));
                } else {
                    updatedBlocks.add(block);
                }
            }
            updatedPages.add(page.withBlocks(updatedBlocks));
        }
        if (!found) {
            return Optional.empty();
        }

        UnifiedDoc updatedDoc = new UnifiedDoc(
                doc.schemaVersion(), doc.sourceName(), doc.sourceSha256(),
                doc.engine(), doc.parsedAt(), updatedPages, doc.issues());
        entity.updateContent(UnifiedDocJson.write(updatedDoc));
        documents.save(entity);
        return findRawTable(parsedId, documentId, sourceName, pageNo, blockId);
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
