package io.docrefinery.storage;

import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * 測試用 PostgreSQL 容器。沿用 compose 的 pgvector 映像（本機已有，不必另外下載），與執行環境一致。
 */
public final class PostgresContainers {

    /** 與 deploy/docker-compose.yml 相同的映像。 */
    public static final DockerImageName IMAGE =
            DockerImageName.parse("pgvector/pgvector:0.8.7-pg18").asCompatibleSubstituteFor("postgres");

    private PostgresContainers() {
    }

    /** 建立新的容器（尚未啟動）。 */
    public static PostgreSQLContainer create() {
        return new PostgreSQLContainer(IMAGE);
    }
}
