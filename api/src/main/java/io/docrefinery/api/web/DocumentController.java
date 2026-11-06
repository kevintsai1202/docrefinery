package io.docrefinery.api.web;

import io.docrefinery.api.document.DocumentSummary;
import io.docrefinery.api.document.DocumentViewService;
import io.docrefinery.api.intake.DocumentIntakeService;
import io.docrefinery.api.intake.UploadPolicy;
import io.docrefinery.api.project.ProjectService;
import io.docrefinery.api.task.TaskTransactions;
import io.docrefinery.api.task.TaskView;
import io.docrefinery.api.task.UploadOutcome;
import io.docrefinery.storage.document.DocumentEntity;
import io.docrefinery.storage.document.DocumentRef;
import java.io.IOException;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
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
     */
    public record UploadResponse(UUID documentId, UUID projectId, TaskView task) {
    }

    private final DocumentIntakeService intake;
    private final TaskTransactions tx;
    private final DocumentViewService views;
    private final ProjectService projects;

    public DocumentController(DocumentIntakeService intake, TaskTransactions tx, DocumentViewService views,
            ProjectService projects) {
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
            return ResponseEntity.status(HttpStatus.ACCEPTED)
                    .body(new UploadResponse(o.documentId(), o.projectId(), o.task()));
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
