package io.docrefinery.api.project;

import io.docrefinery.api.config.DocrefineryProperties;
import io.docrefinery.storage.project.ProjectEntity;
import io.docrefinery.storage.project.ProjectRepository;
import io.docrefinery.storage.project.ProjectTopicEntity;
import io.docrefinery.storage.project.ProjectTopicRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 專案與議題清單的維護。
 */
@Service
public class ProjectService {

    /** 議題上限：Jev Choice 最多 255 個選項，保留一個給「其他」。 */
    public static final int MAX_TOPICS = 254;
    /** 議題名稱長度上限（V6 VARCHAR(100)）。 */
    public static final int MAX_TOPIC_NAME = 100;

    private final ProjectRepository projects;
    private final ProjectTopicRepository topics;
    private final ProfileCatalog profiles;
    private final Clock clock;
    private final DocrefineryProperties props;

    public ProjectService(ProjectRepository projects, ProjectTopicRepository topics, ProfileCatalog profiles,
            Clock clock, DocrefineryProperties props) {
        this.projects = projects;
        this.topics = topics;
        this.profiles = profiles;
        this.clock = clock;
        this.props = props;
    }

    /** 專案與議題的對外表示。 */
    public record ProjectView(UUID id, String name, String domain, Instant createdAt, List<TopicView> topics) {
    }

    /**
     * 議題。
     *
     * @param source AI（採用 AI 建議）或 USER（使用者補充）
     */
    public record TopicView(String name, String description, String source) {
    }

    /** 輸入不合法（回 400）。 */
    public static class InvalidInputException extends IllegalArgumentException {
        public InvalidInputException(String message) {
            super(message);
        }
    }

    /** 名稱重複（回 409）。 */
    public static class DuplicateNameException extends IllegalStateException {
        public DuplicateNameException(String message) {
            super(message);
        }
    }

    /**
     * 建立專案。
     *
     * @throws InvalidInputException  名稱空白或領域不存在
     * @throws DuplicateNameException 同租戶已有同名專案
     */
    @Transactional
    public ProjectView create(String name, String domain) {
        String n = name == null ? "" : name.strip();
        if (n.isEmpty() || n.length() > 200) {
            throw new InvalidInputException("專案名稱須為 1～200 字");
        }
        if (profiles.find(domain).isEmpty()) {
            throw new InvalidInputException("未知的領域：" + domain);
        }
        if (projects.existsByTenantIdAndName(props.tenant(), n)) {
            throw new DuplicateNameException("已有同名專案：" + n);
        }
        ProjectEntity p = projects.save(ProjectEntity.of(props.tenant(), n, domain, clock.instant()));
        return view(p);
    }

    @Transactional(readOnly = true)
    public List<ProjectView> list() {
        return projects.findByTenantIdOrderByCreatedAtAsc(props.tenant()).stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public Optional<ProjectView> get(UUID id) {
        return find(id).map(this::view);
    }

    /** 專案是否存在（同租戶）。 */
    @Transactional(readOnly = true)
    public boolean exists(UUID id) {
        return find(id).isPresent();
    }

    /** 專案實體（同租戶）。 */
    @Transactional(readOnly = true)
    public Optional<ProjectEntity> find(UUID id) {
        return projects.findByIdAndTenantId(id, props.tenant());
    }

    /**
     * 整批取代專案的議題清單（順序即顯示順序）。
     *
     * @throws InvalidInputException 名稱空白或過長、名稱重複、來源不合法、超過 {@link #MAX_TOPICS} 個
     */
    @Transactional
    public Optional<ProjectView> replaceTopics(UUID projectId, List<TopicView> input) {
        Optional<ProjectEntity> project = find(projectId);
        if (project.isEmpty()) {
            return Optional.empty();
        }
        List<TopicView> list = input == null ? List.of() : input;
        if (list.size() > MAX_TOPICS) {
            throw new InvalidInputException("議題最多 " + MAX_TOPICS + " 個（Jev 分類上限，保留一個給「其他」）");
        }
        Set<String> seen = new HashSet<>();
        Instant now = clock.instant();
        topics.deleteByProjectId(projectId);
        for (int i = 0; i < list.size(); i++) {
            TopicView t = list.get(i);
            String name = t == null || t.name() == null ? "" : t.name().strip();
            if (name.isEmpty() || name.length() > MAX_TOPIC_NAME) {
                throw new InvalidInputException("議題名稱須為 1～" + MAX_TOPIC_NAME + " 字（第 " + (i + 1) + " 項）");
            }
            if (!seen.add(name)) {
                throw new InvalidInputException("議題名稱重複：" + name);
            }
            if (!"AI".equals(t.source()) && !"USER".equals(t.source())) {
                throw new InvalidInputException("議題來源須為 AI 或 USER：" + name);
            }
            String desc = t.description() == null || t.description().isBlank() ? null : t.description().strip();
            topics.save(ProjectTopicEntity.of(projectId, name, desc, t.source(), i, now));
        }
        return Optional.of(view(project.get()));
    }

    private ProjectView view(ProjectEntity p) {
        List<TopicView> list = topics.findByProjectIdOrderByOrdinalAsc(p.getId()).stream()
                .map(t -> new TopicView(t.getName(), t.getDescription(), t.getSource())).toList();
        return new ProjectView(p.getId(), p.getName(), p.getDomain(), p.getCreatedAt(), list);
    }
}
