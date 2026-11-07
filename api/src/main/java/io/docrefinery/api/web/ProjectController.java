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

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setSchema(io.docrefinery.api.project.ProjectSchemaService schema) {
        this.schema = schema;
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
