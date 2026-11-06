package io.docrefinery.storage.project;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * 專案的一個議題（表 project_topic）。
 */
@Entity
@Table(name = "project_topic")
public class ProjectTopicEntity {

    @Id
    private UUID id;

    @Column(name = "project_id", nullable = false)
    private UUID projectId;

    @Column(nullable = false)
    private String name;

    private String description;

    /** AI（採用 AI 建議）或 USER（使用者補充）。 */
    @Column(nullable = false)
    private String source;

    /** 顯示順序（0 起）。 */
    @Column(nullable = false)
    private int ordinal;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /** JPA 用。 */
    protected ProjectTopicEntity() {
    }

    /** 建立議題，id 自動產生。 */
    public static ProjectTopicEntity of(UUID projectId, String name, String description, String source, int ordinal,
            Instant now) {
        ProjectTopicEntity t = new ProjectTopicEntity();
        t.id = UUID.randomUUID();
        t.projectId = projectId;
        t.name = name;
        t.description = description;
        t.source = source;
        t.ordinal = ordinal;
        t.createdAt = now;
        return t;
    }

    public String getName() {
        return name;
    }

    public String getDescription() {
        return description;
    }

    public String getSource() {
        return source;
    }

    public int getOrdinal() {
        return ordinal;
    }
}
