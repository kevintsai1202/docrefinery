package io.docrefinery.api.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 設定 API：全域值、專案覆寫、範圍檢查、重設、修改紀錄與還原；唯讀資訊的金鑰遮罩。
 */
@SpringBootTest(properties = {
        "docrefinery.worker.enabled=false",
        "docrefinery.ai.llm.api-key=",
        "docrefinery.ai.jev.api-key=",
        "docrefinery.ai.voyage.api-key=",
        // 金鑰空白時不建立 AI 元件；這裡只驗證唯讀資訊的遮罩，改用另一個鍵設定值
        "docrefinery.ai.voyage.base-url=https://voyage.example"
})
@AutoConfigureMockMvc
@Testcontainers
class SettingsFlowIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:0.8.7-pg18").asCompatibleSubstituteFor("postgres"));

    @Container
    static final GenericContainer<?> RUSTFS = new GenericContainer<>("rustfs/rustfs:1.0.4")
            .withExposedPorts(9000)
            .withEnv("RUSTFS_ACCESS_KEY", "it-access")
            .withEnv("RUSTFS_SECRET_KEY", "it-secret-key")
            .waitingFor(Wait.forHttp("/health").forPort(9000).forStatusCode(200));

    @DynamicPropertySource
    static void s3(DynamicPropertyRegistry r) {
        r.add("docrefinery.s3.endpoint", () -> "http://" + RUSTFS.getHost() + ":" + RUSTFS.getMappedPort(9000));
        r.add("docrefinery.s3.access-key", () -> "it-access");
        r.add("docrefinery.s3.secret-key", () -> "it-secret-key");
        r.add("docrefinery.s3.bucket", () -> "docrefinery-it");
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mvc;

    @Test
    void globalProjectResetHistoryAndRevert() throws Exception {
        String projectId = json(mvc.perform(post("/api/v1/projects").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"設定測試\",\"domain\":\"gov-statistics\"}")).andExpect(status().isCreated()))
                .path("id").asString();

        JsonNode all = json(mvc.perform(get("/api/v1/settings")).andExpect(status().isOk()));
        assertThat(setting(all.path("settings"), "classify.review-threshold").path("source").asString()).isEqualTo("DEFAULT");
        // 唯讀資訊：金鑰未設定、不含任何密碼欄位
        String readOnly = all.path("readOnly").toString();
        assertThat(readOnly).contains("未設定").doesNotContain("it-secret-key").doesNotContain("password");

        // 全域 0.5 → 專案覆寫 0.7
        put("classify.review-threshold", "{\"value\":\"0.5\",\"actor\":\"王小明\"}").andExpect(status().isOk());
        put("classify.review-threshold", "{\"value\":\"0.7\",\"projectId\":\"" + projectId + "\",\"actor\":\"王小明\"}")
                .andExpect(status().isOk());
        JsonNode global = json(mvc.perform(get("/api/v1/settings")));
        JsonNode project = json(mvc.perform(get("/api/v1/settings").param("projectId", projectId)));
        assertThat(setting(global.path("settings"), "classify.review-threshold").path("value").asString()).isEqualTo("0.5");
        JsonNode p = setting(project.path("settings"), "classify.review-threshold");
        assertThat(p.path("value").asString()).isEqualTo("0.7");
        assertThat(p.path("source").asString()).isEqualTo("PROJECT");

        // 檢查：超出範圍、型別錯、只能全域的設定做專案覆寫 → 400；不存在的鍵 → 404
        put("classify.review-threshold", "{\"value\":\"2\"}").andExpect(status().isBadRequest());
        put("search.min-hits", "{\"value\":\"三\"}").andExpect(status().isBadRequest());
        put("chunk.max-chars", "{\"value\":\"600\",\"projectId\":\"" + projectId + "\"}").andExpect(status().isBadRequest());
        put("no.such.key", "{\"value\":\"1\"}").andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/settings").param("projectId", UUID.randomUUID().toString()))
                .andExpect(status().isNotFound());

        // 重設專案覆寫 → 回到全域 0.5
        mvc.perform(delete("/api/v1/settings/{key}", "classify.review-threshold").param("projectId", projectId)
                .param("actor", "王小明")).andExpect(status().isOk());
        JsonNode afterReset = json(mvc.perform(get("/api/v1/settings").param("projectId", projectId)));
        assertThat(setting(afterReset.path("settings"), "classify.review-threshold").path("source").asString())
                .isEqualTo("GLOBAL");

        // 修改紀錄（新到舊）：重設、專案 0.7、全域 0.5；還原最早那筆（全域 0.5 的舊值是預設）→ 全域回到預設
        JsonNode history = json(mvc.perform(get("/api/v1/settings/{key}/history", "classify.review-threshold"))
                .andExpect(status().isOk()));
        assertThat(history).hasSize(3);
        assertThat(history.get(0).path("newValue").isNull()).isTrue();
        String firstGlobal = history.get(2).path("id").asString();
        mvc.perform(post("/api/v1/settings/audit/{id}/revert", firstGlobal).contentType(MediaType.APPLICATION_JSON)
                .content("{\"actor\":\"李大華\"}")).andExpect(status().isNoContent());
        JsonNode reverted = json(mvc.perform(get("/api/v1/settings")));
        assertThat(setting(reverted.path("settings"), "classify.review-threshold").path("source").asString())
                .isEqualTo("DEFAULT");
        assertThat(json(mvc.perform(get("/api/v1/settings/history"))).get(0).path("actor").asString()).isEqualTo("李大華");
    }

    private ResultActions put(String key, String body) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .put("/api/v1/settings/{key}", key).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static JsonNode setting(JsonNode settings, String key) {
        return StreamSupport.stream(settings.spliterator(), false).filter(s -> s.path("key").asString().equals(key))
                .findFirst().orElseThrow();
    }

    private static JsonNode json(ResultActions r) throws Exception {
        return JSON.readTree(r.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }
}
