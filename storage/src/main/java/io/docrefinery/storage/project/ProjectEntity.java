package io.docrefinery.storage.project;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * 專案（知識庫，表 project）：選定領域與議題清單，同專案的文件共用同一份議題，跨文件比較才一致。
 */
@Entity
@Table(name = "project")
public class ProjectEntity {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(nullable = false)
    private String name;

    /** 領域代號（profiles/*.yaml 的 id）；預設專案為 null。 */
    private String domain;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /** JPA 用。 */
    protected ProjectEntity() {
    }

    /** 建立專案，id 自動產生。 */
    public static ProjectEntity of(String tenantId, String name, String domain, Instant now) {
        ProjectEntity p = new ProjectEntity();
        p.id = UUID.randomUUID();
        p.tenantId = tenantId;
        p.name = name;
        p.domain = domain;
        p.createdAt = now;
        return p;
    }

    public UUID getId() {
        return id;
    }

    public String getTenantId() {
        return tenantId;
    }

    public String getName() {
        return name;
    }

    public String getDomain() {
        return domain;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
