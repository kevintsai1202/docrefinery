package io.docrefinery.api.web;

import io.docrefinery.api.project.ProfileCatalog;
import io.docrefinery.api.project.ProjectService;
import io.docrefinery.api.project.ProjectService.ProjectView;
import io.docrefinery.api.project.ProjectService.TopicView;
import io.docrefinery.api.project.TopicSuggester;
import io.docrefinery.core.profile.DomainProfile;
import io.docrefinery.core.profile.TopicDefinition;
import io.docrefinery.storage.chunk.ChunkTopicStore;
import io.docrefinery.storage.chunk.ChunkTopicView;
import io.docrefinery.storage.project.ProjectEntity;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * 領域與專案（知識庫）：選領域建立專案 → 取 AI 建議議題 → 勾選並補充後儲存。
 * 設定頁在 {@code /projects/index.html}。
 */
@RestController
@RequestMapping("/api/v1")
public class ProjectController {

    private final ProjectService projects;
    private final ProfileCatalog profiles;
    /** 沒有 LLM 金鑰時不存在。 */
    private final ObjectProvider<TopicSuggester> suggester;
    /** 切塊議題歸類結果。 */
    private final ChunkTopicStore chunkTopics;
    /** 報告×議題摘要。 */
    private final io.docrefinery.storage.summary.TopicSummaryStore summaryStore;
    /** 執行期設定（待審門檻依專案取值）。 */
    private final io.docrefinery.api.settings.RuntimeSettings settings;

    public ProjectController(ProjectService projects, ProfileCatalog profiles, ObjectProvider<TopicSuggester> suggester,
            ChunkTopicStore chunkTopics, io.docrefinery.storage.summary.TopicSummaryStore summaryStore,
            io.docrefinery.api.settings.RuntimeSettings settings) {
        this.settings = settings;
        this.summaryStore = summaryStore;
        this.chunkTopics = chunkTopics;
        this.projects = projects;
        this.profiles = profiles;
        this.suggester = suggester;
    }

    /** 專案的表格種類與維度；單元測試未注入時為 null（不套用範本）。 */
    private io.docrefinery.api.project.ProjectSchemaService schema;
    /** 專案文件清單存取。 */
    private io.docrefinery.storage.document.ProjectDocumentStore projectDocuments;
    /** 解析結果檢視服務（抽取圖檔與原始表格附件）。 */
    private io.docrefinery.api.document.DocumentViewService documentViews;
    /** 表格與事實存取。 */
    private io.docrefinery.storage.table.TableFactStore tableStore;
    /** 系統組態（租戶代號）。 */
    private io.docrefinery.api.config.DocrefineryProperties props;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setSchema(io.docrefinery.api.project.ProjectSchemaService schema) {
        this.schema = schema;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setViewerDependencies(
            io.docrefinery.storage.document.ProjectDocumentStore projectDocuments,
            io.docrefinery.api.document.DocumentViewService documentViews,
            io.docrefinery.storage.table.TableFactStore tableStore,
            io.docrefinery.api.config.DocrefineryProperties props) {
        this.projectDocuments = projectDocuments;
        this.documentViews = documentViews;
        this.tableStore = tableStore;
        this.props = props;
    }

    /** 建立專案的輸入。 */
    public record CreateProject(String name, String domain) {
    }

    /** AI 建議議題。 */
    public record SuggestionsView(List<TopicDefinition> topics) {
    }

    /** 可選的領域（profiles/*.yaml）。 */
    @GetMapping("/domains")
    public List<DomainProfile> domains() {
        return profiles.all();
    }

    @GetMapping("/projects")
    public List<ProjectView> list() {
        return projects.list();
    }

    @PostMapping("/projects")
    public ResponseEntity<ProjectView> create(@RequestBody CreateProject body) {
        ProjectView created = projects.create(body.name(), body.domain());
        // 新專案：複製領域範本的表格種類與維度，之後在專案頁調整
        if (schema != null) {
            schema.initialize(created.id(), created.domain());
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/projects/{id}")
    public ProjectView get(@PathVariable UUID id) {
        return projects.get(id).orElseThrow(() -> notFound(id));
    }

    /**
     * 依專案的領域取 AI 建議議題（不存檔）。沒有 LLM 金鑰回 503；預設專案沒有領域回 400。
     */
    @PostMapping("/projects/{id}/topic-suggestions")
    public SuggestionsView suggest(@PathVariable UUID id) {
        TopicSuggester s = suggester.getIfAvailable();
        if (s == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "未設定 LLM（.env 的 API_KEY），無法產生建議議題");
        }
        ProjectEntity p = projects.find(id).orElseThrow(() -> notFound(id));
        DomainProfile domain = profiles.find(p.getDomain()).orElseThrow(
                () -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "專案沒有領域或領域設定已移除：" + p.getDomain()));
        return new SuggestionsView(s.suggest(domain, id, p.getName()));
    }

    /** 專案內某議題的跨文件摘要（之後跨縣市比較用）。 */
    @GetMapping("/projects/{id}/summaries")
    public List<DocumentController.SummaryView> summaries(@PathVariable UUID id,
            @org.springframework.web.bind.annotation.RequestParam("topic") String topic) {
        if (!projects.exists(id)) {
            throw notFound(id);
        }
        return summaryStore.forProjectTopic(id, topic).stream().map(DocumentController.SummaryView::of).toList();
    }

    /** 待人工覆核的切塊（歸到「其他」或信心低於專案的待審門檻；門檻改了立即生效），依文件與切塊順序。 */
    @GetMapping("/projects/{id}/review")
    public List<ChunkTopicView> review(@PathVariable UUID id) {
        if (!projects.exists(id)) {
            throw notFound(id);
        }
        return chunkTopics.reviewForProject(id, settings.reviewThreshold(id));
    }

    /** 整批取代議題清單（順序即顯示順序）。專案內文件會重新排入歸類。 */
    @PutMapping("/projects/{id}/topics")
    public ProjectView replaceTopics(@PathVariable UUID id, @RequestBody List<TopicView> topics) {
        return projects.replaceTopics(id, topics).orElseThrow(() -> notFound(id));
    }

    /**
     * 專案下的所有檔案清單（含解析狀態、頁數、表格入庫狀態與建立時間）。
     *
     * @param id 專案 id
     * @return 專案檔案摘要清單
     */
    @GetMapping("/projects/{id}/documents")
    public List<io.docrefinery.storage.document.ProjectDocumentStore.ProjectDocumentRow> documents(
            @PathVariable UUID id) {
        if (!projects.exists(id)) {
            throw notFound(id);
        }
        String tenant = props != null ? props.tenant() : "default";
        return projectDocuments.listByProject(tenant, id);
    }

    /**
     * 專案附件總覽回應（包含圖檔清單、已入庫表格清單與未入庫的原始表格清單）。
     *
     * @param images    圖檔附件清單
     * @param tables    已入庫的表格附件清單（doc_table）
     * @param rawTables 未入庫但存在於解析結果中的原始表格清單（例如預設專案）
     */
    public record ProjectAttachmentsView(
            List<io.docrefinery.api.document.DocumentViewService.ImageAttachment> images,
            List<io.docrefinery.storage.table.TableDetail> tables,
            List<io.docrefinery.api.document.DocumentViewService.RawTableAttachment> rawTables) {
    }

    /**
     * 待審表格清單，依品質分數由高到低（越高越需要先處理），附扣分原因。
     *
     * @param id  專案 id
     * @param all true 時列出全部表格（含不需待審的）
     */
    @GetMapping("/projects/{id}/table-review")
    public List<io.docrefinery.api.table.TableReviewScore.Scored> tableReview(@PathVariable UUID id,
            @org.springframework.web.bind.annotation.RequestParam(value = "all", defaultValue = "false") boolean all) {
        if (!projects.exists(id)) {
            throw notFound(id);
        }
        java.util.Set<UUID> notes = tableStore.tablesWithNote(id);
        return tableStore.tablesByProject(id).stream().filter(t -> all || t.needsReview())
                .map(t -> io.docrefinery.api.table.TableReviewScore.score(t, notes.contains(t.id())))
                .sorted(java.util.Comparator.comparingInt(io.docrefinery.api.table.TableReviewScore.Scored::score)
                        .reversed())
                .toList();
    }

    /**
     * 查詢專案下的附件清單（包含所有已解析文件的圖檔、已入庫表格與未入庫的原始表格；可選傳 documentId 篩選單一文件）。
     *
     * @param id         專案 id
     * @param documentId 限定單一文件 id（可為 null）
     * @return 圖檔與表格附件清單
     */
    @GetMapping("/projects/{id}/attachments")
    public ProjectAttachmentsView attachments(
            @PathVariable UUID id,
            @org.springframework.web.bind.annotation.RequestParam(value = "documentId", required = false) UUID documentId) {
        if (!projects.exists(id)) {
            throw notFound(id);
        }
        String tenant = props != null ? props.tenant() : "default";
        List<io.docrefinery.storage.document.ProjectDocumentStore.ProjectDocumentRow> docs =
                projectDocuments.listByProject(tenant, id);
        List<io.docrefinery.storage.table.TableDetail> allTables = tableStore.tablesByProject(id).stream()
                .filter(t -> documentId == null || documentId.equals(t.documentId()))
                .toList();
        java.util.Set<String> indexedKeys = new java.util.HashSet<>();
        for (var t : allTables) {
            indexedKeys.add(t.documentId() + ":" + t.pageNo() + ":" + t.blockId());
        }

        List<io.docrefinery.api.document.DocumentViewService.ImageAttachment> allImages = new java.util.ArrayList<>();
        List<io.docrefinery.api.document.DocumentViewService.RawTableAttachment> unindexedRawTables = new java.util.ArrayList<>();
        for (var d : docs) {
            if (documentId != null && !documentId.equals(d.documentId())) {
                continue;
            }
            if (d.parsedDocumentId() != null) {
                allImages.addAll(documentViews.images(d.parsedDocumentId(), d.documentId(), d.sourceName()));
                for (var rt : documentViews.rawTables(d.parsedDocumentId(), d.documentId(), d.sourceName())) {
                    String key = d.documentId() + ":" + rt.pageNo() + ":" + rt.blockId();
                    if (!indexedKeys.contains(key)) {
                        unindexedRawTables.add(rt);
                    }
                }
            }
        }
        return new ProjectAttachmentsView(allImages, allTables, unindexedRawTables);
    }

    @ExceptionHandler(ProjectService.InvalidInputException.class)
    ResponseEntity<org.springframework.http.ProblemDetail> invalid(ProjectService.InvalidInputException e) {
        return ResponseEntity.badRequest()
                .body(org.springframework.http.ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage()));
    }

    @ExceptionHandler(ProjectService.DuplicateNameException.class)
    ResponseEntity<org.springframework.http.ProblemDetail> duplicate(ProjectService.DuplicateNameException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(org.springframework.http.ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage()));
    }

    private static ResponseStatusException notFound(UUID id) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到專案：" + id);
    }
}
