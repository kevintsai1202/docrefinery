package io.docrefinery.storage.s3;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * S3ObjectStore 對 RustFS 的整合測試（Testcontainers）。不使用 MinIO（社群版已封存）。
 */
@Testcontainers
class S3ObjectStoreIT {

    private static final String ACCESS_KEY = "it-access";
    private static final String SECRET_KEY = "it-secret-key";

    /** 與 deploy/.env 相同版本的 RustFS；Testcontainers 無專用模組，用 GenericContainer 並以 /health 判斷就緒。 */
    @Container
    static final GenericContainer<?> RUSTFS = new GenericContainer<>("rustfs/rustfs:1.0.4")
            .withExposedPorts(9000)
            .withEnv("RUSTFS_ACCESS_KEY", ACCESS_KEY)
            .withEnv("RUSTFS_SECRET_KEY", SECRET_KEY)
            .waitingFor(Wait.forHttp("/health").forPort(9000).forStatusCode(200));

    private static S3ObjectStore store;

    @BeforeAll
    static void setUp() {
        S3Settings settings = new S3Settings(
                "http://" + RUSTFS.getHost() + ":" + RUSTFS.getMappedPort(9000),
                "us-east-1", ACCESS_KEY, SECRET_KEY, "docrefinery-it", true, true);
        store = S3ObjectStore.create(settings);
        store.ensureBucket();
    }

    @Test
    void putGetAndExists() {
        byte[] content = "%PDF-1.7 測試內容".getBytes(StandardCharsets.UTF_8);

        store.put("sources/abc", content, "application/pdf");

        assertThat(store.exists("sources/abc")).isTrue();
        assertThat(store.get("sources/abc")).hasValueSatisfying(b -> assertThat(b).isEqualTo(content));
    }

    @Test
    void missingObjectIsEmptyNotError() {
        assertThat(store.get("sources/none")).isEmpty();
        assertThat(store.exists("sources/none")).isFalse();
    }

    /** 物件鍵含中文與子目錄。 */
    @Test
    void supportsUnicodeKeys() {
        store.put("images/表格/第1頁.png", new byte[]{1, 2, 3}, "image/png");

        assertThat(store.get("images/表格/第1頁.png")).hasValueSatisfying(b -> assertThat(b).containsExactly(1, 2, 3));
    }

    /** ensureBucket 重複呼叫不出錯（bucket 已存在時略過）。 */
    @Test
    void ensureBucketIsIdempotent() {
        store.ensureBucket();
        store.ensureBucket();
    }
}
