package io.docrefinery.api.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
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
 * 表格種類與維度全流程：建專案自動複製範本 → 修改種類與維度 → 驗證錯誤回 400 → 修改紀錄 → 補範本不覆蓋既有修改。
 */
@SpringBootTest(properties = "docrefinery.worker.enabled=false")
@AutoConfigureMockMvc
@Testcontainers
class ProjectSchemaFlowIT {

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
    void projectSchemaLifecycle() throws Exception {
        String id = json(mvc.perform(post("/api/v1/projects").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"維度測試\",\"domain\":\"gov-statistics\"}")).andExpect(status().isCreated()))
                .path("id").asString();

        // 建專案時已複製範本
        JsonNode schema = json(mvc.perform(get("/api/v1/projects/{id}/schema", id)).andExpect(status().isOk()));
        assertThat(schema.path("categories").size()).isEqualTo(9);
        assertThat(schema.path("dimensions").get(0).path("code").asString()).isEqualTo("region");

        // 只留一個種類並改名；新增一個自訂種類
        mvc.perform(put("/api/v1/projects/{id}/schema/categories", id).param("actor", "王小明")
                .contentType(MediaType.APPLICATION_JSON).content("""
                        [{"code":"manpower","name":"人力","keywords":["人力運用"],"expectedDimensions":["sex"],"source":"TEMPLATE"},
                         {"code":"traffic","name":"交通","keywords":["交通事故"],"expectedDimensions":["region"],"source":"USER"}]
                        """)).andExpect(status().isOk());
        // 同義詞衝突：400，不寫入
        mvc.perform(put("/api/v1/projects/{id}/schema/dimensions", id).contentType(MediaType.APPLICATION_JSON)
                .content("""
                        [{"code":"region","name":"縣市","required":true,"source":"USER","values":[
                          {"value":"臺北市","synonyms":["北市"],"source":"USER"},
                          {"value":"新北市","synonyms":["北市"],"source":"USER"}]}]
                        """)).andExpect(status().isBadRequest());

        JsonNode after = json(mvc.perform(get("/api/v1/projects/{id}/schema", id)));
        assertThat(after.path("categories").size()).isEqualTo(2);
        assertThat(after.path("categories").get(0).path("name").asString()).isEqualTo("人力");
        assertThat(after.path("dimensions").size()).isEqualTo(7);

        // 修改紀錄：誰改了哪些
        JsonNode history = json(mvc.perform(get("/api/v1/projects/{id}/schema/history", id)).andExpect(status().isOk()));
        assertThat(history.findValuesAsString("actor")).contains("王小明");
        assertThat(history.findValuesAsString("target")).contains("category:manpower", "category:traffic",
                "category:wage");

        // 補上範本：刪掉的種類補回，改過的「人力」不被覆蓋
        JsonNode applied = json(mvc.perform(post("/api/v1/projects/{id}/schema/apply-template", id))
                .andExpect(status().isOk()));
        assertThat(applied.path("categories").size()).isEqualTo(10);
        assertThat(applied.path("categories").get(0).path("name").asString()).isEqualTo("人力");
    }

    private static JsonNode json(ResultActions r) throws Exception {
        return JSON.readTree(r.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }
}
