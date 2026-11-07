package io.docrefinery.api.project;

import io.docrefinery.api.config.DocrefineryProperties;
import io.docrefinery.storage.chunk.ChunkTopicStore;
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
    /** 歸類時「不屬於任何議題」的保留名稱（與 ChunkClassifier.OTHER 相同）。 */
    public static final String OTHER_TOPIC = "其他";

    private final ProjectRepository projects;
    private final ProjectTopicRepository topics;
    private final ProfileCatalog profiles;
    /** 議題改變時清除專案內文件的歸類結果。 */
    private final ChunkTopicStore chunkTopics;
    private final Clock clock;
    private final DocrefineryProperties props;

    public ProjectService(ProjectRepository projects, ProjectTopicRepository topics, ProfileCatalog profiles,
            ChunkTopicStore chunkTopics, Clock clock, DocrefineryProperties props) {
        this.chunkTopics = chunkTopics;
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

    /** 專案的議題名稱。 */
    @Transactional(readOnly = true)
    public Set<String> topicNames(UUID projectId) {
        Set<String> names = new HashSet<>();
        topics.findByProjectIdOrderByOrdinalAsc(projectId).forEach(t -> names.add(t.getName()));
        return names;
    }

    /** 專案實體（同租戶）。 */
    @Transactional(readOnly = true)
    public Optional<ProjectEntity> find(UUID id) {
        return projects.findByIdAndTenantId(id, props.tenant());
    }

    /**
     * 整批取代專案的議題清單（順序即顯示順序）。
     *
     * @throws InvalidInputException 名稱空白或過長、名稱重複、名為「其他」、來源不合法、超過 {@link #MAX_TOPICS} 個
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
        // 議題內容（名稱＋說明）沒變就不重新歸類：只改順序或原樣儲存不該重送 Jev
        Set<String> before = signature(topics.findByProjectIdOrderByOrdinalAsc(projectId).stream()
                .map(t -> new TopicView(t.getName(), t.getDescription(), t.getSource())).toList());
        boolean changed = !before.equals(signature(list));
        topics.deleteByProjectId(projectId);
        for (int i = 0; i < list.size(); i++) {
            TopicView t = list.get(i);
            String name = t == null || t.name() == null ? "" : t.name().strip();
            if (name.isEmpty() || name.length() > MAX_TOPIC_NAME) {
                throw new InvalidInputException("議題名稱須為 1～" + MAX_TOPIC_NAME + " 字（第 " + (i + 1) + " 項）");
            }
            if (OTHER_TOPIC.equals(name)) {
                throw new InvalidInputException("「" + OTHER_TOPIC + "」保留給不屬於任何議題的內容，請改用其他名稱");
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
        // 議題改變：專案內文件的舊歸類清除、重新排入歸類
        if (changed) {
            chunkTopics.resetProject(projectId);
        }
        return Optional.of(view(project.get()));
    }

    /** 議題清單的比對鍵：名稱＋說明（去前後空白，空白說明視同沒有），不含順序與來源。 */
    private static Set<String> signature(List<TopicView> list) {
        Set<String> s = new HashSet<>();
        for (TopicView t : list) {
            String name = t == null || t.name() == null ? "" : t.name().strip();
            String desc = t == null || t.description() == null ? "" : t.description().strip();
            s.add(name + "\u0000" + desc);
        }
        return s;
    }

    private ProjectView view(ProjectEntity p) {
        List<TopicView> list = topics.findByProjectIdOrderByOrdinalAsc(p.getId()).stream()
                .map(t -> new TopicView(t.getName(), t.getDescription(), t.getSource())).toList();
        return new ProjectView(p.getId(), p.getName(), p.getDomain(), p.getCreatedAt(), list);
    }
}
