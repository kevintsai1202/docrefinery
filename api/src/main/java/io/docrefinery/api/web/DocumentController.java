package io.docrefinery.api.web;

import io.docrefinery.api.document.DocumentSummary;
import io.docrefinery.api.document.DocumentViewService;
import io.docrefinery.api.intake.DocumentIntakeService;
import io.docrefinery.api.intake.UploadPolicy;
import io.docrefinery.api.project.ProjectService;
import io.docrefinery.api.task.TaskTransactions;
import io.docrefinery.api.task.TaskView;
import io.docrefinery.api.task.UploadOutcome;
import io.docrefinery.storage.chunk.ChunkTopicStore;
import io.docrefinery.storage.chunk.ChunkTopicView;
import io.docrefinery.storage.document.DocumentEntity;
import io.docrefinery.storage.summary.TopicSummaryStore;
import io.docrefinery.storage.summary.TopicSummaryView;
import io.docrefinery.storage.document.DocumentRef;
import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

/**
 * 文件上傳與解析結果。
 */
@RestController
@RequestMapping("/api/v1/documents")
public class DocumentController {

    /**
     * 上傳回應。
     *
     * @param documentId 文件 id（之後查詢、檢視、稽核都用它）
     * @param projectId  所屬專案
     * @param task       解析任務（輪詢 /api/v1/tasks/{id} 看進度）
     * @param duplicate  同專案已有同內容的文件：未新增，documentId 為既有文件（回 200 而非 202）
     */
    public record UploadResponse(UUID documentId, UUID projectId, TaskView task, boolean duplicate) {
    }

    private final DocumentIntakeService intake;
    private final TaskTransactions tx;
    private final DocumentViewService views;
    private final ProjectService projects;
    /** 切塊議題歸類結果。 */
    private final ChunkTopicStore chunkTopics;
    private final Clock clock;
    /** 報告×議題摘要。 */
    private final TopicSummaryStore summaryStore;
    /** 執行期設定（待審門檻依專案取值）。 */
    private final io.docrefinery.api.settings.RuntimeSettings settings;

    public DocumentController(DocumentIntakeService intake, TaskTransactions tx, DocumentViewService views,
            ProjectService projects, ChunkTopicStore chunkTopics, Clock clock, TopicSummaryStore summaryStore,
            io.docrefinery.api.settings.RuntimeSettings settings) {
        this.settings = settings;
        this.summaryStore = summaryStore;
        this.chunkTopics = chunkTopics;
        this.clock = clock;
        this.projects = projects;
        this.intake = intake;
        this.tx = tx;
        this.views = views;
    }

    /**
     * 上傳文件並建立解析任務。回 202：文件 id 當下就有；快取命中時任務狀態直接是 PARSED。
     *
     * @param file      multipart 欄位 {@code file}
     * @param projectId 所屬專案；未指定時放預設專案
     */
    /**
     * 重新解析結構版本過期的文件（不必重新上傳）；文件 id 不變，下游自動重跑。
     *
     * @param projectId 只處理此專案；未指定為全部
     * @return 重新解析的文件 id 與數量
     */
    @PostMapping("/reparse-outdated")
    public java.util.Map<String, Object> reparseOutdated(
            @RequestParam(value = "projectId", required = false) UUID projectId) {
        java.util.List<UUID> ids = tx.reparseOutdated(projectId);
        return java.util.Map.of("count", ids.size(), "documentIds", ids);
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<UploadResponse> upload(@RequestParam("file") MultipartFile file,
            @RequestParam(value = "projectId", required = false) UUID projectId) throws IOException {
        if (file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "檔案內容為空");
        }
        UUID project = projectId == null ? DocumentEntity.DEFAULT_PROJECT_ID : projectId;
        if (!projects.exists(project)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到專案：" + project);
        }
        try {
            UploadOutcome o = intake.submit(file.getOriginalFilename(), file.getContentType(), file.getBytes(),
                    project);
            boolean duplicate = o.kind() == UploadOutcome.Kind.DUPLICATE;
            return ResponseEntity.status(duplicate ? HttpStatus.OK : HttpStatus.ACCEPTED)
                    .body(new UploadResponse(o.documentId(), o.projectId(), o.task(), duplicate));
        } catch (UploadPolicy.UnsupportedUploadException e) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, e.getMessage());
        } catch (UploadPolicy.UploadTooLargeException e) {
            throw new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE, e.getMessage());
        }
    }

    /** 取合併後的 UnifiedDoc JSON（原樣輸出資料庫內容）。 */
    @GetMapping(value = "/{id}/unified", produces = MediaType.APPLICATION_JSON_VALUE)
    public String unified(@PathVariable UUID id) {
        return tx.documentContent(parsedId(id))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到解析結果：" + id));
    }

    /** Markdown 正文（頁首頁尾已略過；圖片連結指向取圖 API）。 */
    @GetMapping(value = "/{id}/markdown", produces = "text/markdown;charset=UTF-8")
    public String markdown(@PathVariable UUID id) {
        return views.markdown(parsedId(id), id).orElseThrow(() -> notFound(id));
    }

    /** 解析結果摘要（檢視工具的標頭與各頁解析問題）。 */
    @GetMapping("/{id}")
    public DocumentSummary summary(@PathVariable UUID id) {
        return views.summary(parsedId(id), id).orElseThrow(() -> notFound(id));
    }

    /** 預覽：轉到線上檢視工具（靜態頁，見 resources/static/viewer）。 */
    @GetMapping("/{id}/preview")
    public ResponseEntity<Void> preview(@PathVariable UUID id) {
        if (!views.exists(parsedId(id))) {
            throw notFound(id);
        }
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(URI.create("/viewer/index.html?doc=" + id)).build();
    }

    /**
     * 文件的圖片清單（取圖網址、圖說、頁碼、區塊 id）。給前端依切塊的區塊 id 找原圖（報告的 Figure、切塊內容）。
     *
     * @param blocks 只取這些區塊（逗號分隔，例如 #/pictures/0）；不給為全部
     */
    @GetMapping("/{id}/figures")
    public List<DocumentViewService.ImageAttachment> figures(@PathVariable UUID id,
            @org.springframework.web.bind.annotation.RequestParam(value = "blocks", required = false) List<String> blocks) {
        List<DocumentViewService.ImageAttachment> all = views.images(parsedId(id), id, null);
        return blocks == null || blocks.isEmpty() ? all
                : all.stream().filter(a -> blocks.contains(a.blockId())).toList();
    }

    /** 取文件抽出的圖片；檔名格式 p{頁碼}-{序號}.{副檔名}。 */
    @GetMapping("/{id}/images/{file}")
    public ResponseEntity<byte[]> image(@PathVariable UUID id, @PathVariable String file) {
        try {
            DocumentViewService.Image image = views.image(parsedId(id), file)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到圖片：" + file));
            return ResponseEntity.ok().contentType(MediaType.parseMediaType(image.contentType())).body(image.content());
        } catch (DocumentViewService.InvalidImageNameException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    /**
     * 文件的議題歸類：狀態、各議題切塊數、切塊清單（依順序，含頁碼與標題路徑）。
     *
     * @param status PENDING／CLASSIFYING／CLASSIFIED／FAILED（專案沒有議題時一直是 PENDING）
     * @param counts 議題 → 切塊數（含「其他」）
     * @param chunks 各切塊的歸類
     */
    public record DocumentTopics(String status, Map<String, Long> counts, List<ChunkTopicView> chunks) {
    }

    /** 文件的切塊議題歸類結果。 */
    @GetMapping("/{id}/topics")
    public DocumentTopics topics(@PathVariable UUID id) {
        views.ref(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到文件：" + id));
        DocumentRef ref = views.ref(id).orElseThrow();
        List<ChunkTopicView> list = chunkTopics.forDocument(id, settings.reviewThreshold(ref.projectId()));
        Map<String, Long> counts = new LinkedHashMap<>();
        list.forEach(v -> counts.merge(v.topic(), 1L, Long::sum));
        return new DocumentTopics(chunkTopics.classifyStatus(id).orElse("PENDING"), counts, list);
    }

    /**
     * 文件的議題摘要。
     *
     * @param status    摘要狀態 PENDING／SUMMARIZING／SUMMARIZED／FAILED
     * @param summaries 各議題摘要（points 為重點陣列，摘要是導覽用，數字以來源切塊原文為準）
     */
    public record DocumentSummaries(String status, List<SummaryView> summaries) {
    }

    /**
     * 一個議題的摘要。
     *
     * @param points                重點：[{text, sources:[{chunkId, ordinal, pageFrom}], support, needsReview}]
     * @param excludedPendingReview 因待審未納入的切塊數
     */
    public record SummaryView(UUID documentId, String sourceName, String topic, tools.jackson.databind.JsonNode points,
            int excludedPendingReview, String model, java.time.Instant createdAt) {

        static SummaryView of(TopicSummaryView v) {
            return new SummaryView(v.documentId(), v.sourceName(), v.topic(), POINTS_JSON.readTree(v.pointsJson()),
                    v.excludedPendingReview(), v.model(), v.createdAt());
        }
    }

    private static final tools.jackson.databind.json.JsonMapper POINTS_JSON =
            tools.jackson.databind.json.JsonMapper.builder().build();

    /** 文件的報告×議題摘要。 */
    @GetMapping("/{id}/summaries")
    public DocumentSummaries summaries(@PathVariable UUID id) {
        views.ref(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到文件：" + id));
        return new DocumentSummaries(summaryStore.summaryStatus(id).orElse("PENDING"),
                summaryStore.forDocument(id).stream().map(SummaryView::of).toList());
    }

    /**
     * 人工改判的輸入。
     *
     * @param topic    專案議題名稱或「其他」
     * @param reviewer 覆核者（目前沒有登入，由前端填寫；空白記為「未具名」）
     */
    public record TopicReview(String topic, String reviewer) {
    }

    /**
     * 人工改判（或確認）一個切塊的議題。議題須是文件所屬專案的議題或「其他」，否則 400；切塊不屬於該文件 404。
     * 改判後不再待審；專案議題改變或重建索引時，人工結果會與 AI 結果一起清除重來。
     */
    @PutMapping("/{id}/topics/{chunkId}")
    public ChunkTopicView reviewTopic(@PathVariable UUID id, @PathVariable UUID chunkId,
            @RequestBody TopicReview body) {
        DocumentRef ref = views.ref(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到文件：" + id));
        String topic = body.topic() == null ? "" : body.topic().strip();
        if (!projects.topicNames(ref.projectId()).contains(topic) && !ProjectService.OTHER_TOPIC.equals(topic)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "不是此專案的議題：" + topic);
        }
        String reviewer = body.reviewer() == null || body.reviewer().isBlank() ? "未具名" : body.reviewer().strip();
        if (!chunkTopics.review(id, chunkId, topic, reviewer, clock.instant())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到此文件的切塊歸類：" + chunkId);
        }
        return chunkTopics.forDocument(id, settings.reviewThreshold(ref.projectId())).stream()
                .filter(v -> v.chunkId().equals(chunkId)).findFirst()
                .orElseThrow();
    }

    /**
     * 文件 id → 解析結果 id。
     *
     * @throws ResponseStatusException 404 文件不存在；409 尚未解析完成（看上傳回應的任務狀態）
     */
    private UUID parsedId(UUID documentId) {
        DocumentRef ref = views.ref(documentId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到文件：" + documentId));
        if (ref.parsedDocumentId() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "文件尚未解析完成：" + documentId);
        }
        return ref.parsedDocumentId();
    }

    private static ResponseStatusException notFound(UUID id) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到解析結果：" + id);
    }
}
