package io.docrefinery.api.agent;

import static org.assertj.core.api.Assertions.assertThat;

import com.embabel.agent.api.annotation.AchievesGoal;
import com.embabel.agent.api.annotation.Action;
import com.embabel.agent.api.annotation.Agent;
import com.embabel.agent.api.invocation.AgentInvocation;
import com.embabel.agent.core.AgentPlatform;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * 概念驗證：Embabel 一次執行能以兩種結果之一結束（回答，或反問）。
 * 單一目標動作接收「可為 null」的兩種中間結果，依黑板上有哪一個組出結果——驗證規劃器在條件分支下仍能抵達目標。
 */
@SpringBootTest(properties = {"docrefinery.worker.enabled=false", "docrefinery.ai.jev.api-key=",
        "docrefinery.ai.llm.api-key="})
@Testcontainers
@Import(TwoOutcomeAgentIT.ToyConfig.class)
class TwoOutcomeAgentIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            org.testcontainers.utility.DockerImageName.parse("pgvector/pgvector:0.8.7-pg18")
                    .asCompatibleSubstituteFor("postgres"));

    @Container
    static final org.testcontainers.containers.GenericContainer<?> RUSTFS =
            new org.testcontainers.containers.GenericContainer<>("rustfs/rustfs:1.0.4").withExposedPorts(9000)
                    .withEnv("RUSTFS_ACCESS_KEY", "it-access").withEnv("RUSTFS_SECRET_KEY", "it-secret-key")
                    .waitingFor(org.testcontainers.containers.wait.strategy.Wait.forHttp("/health").forPort(9000)
                            .forStatusCode(200));

    @org.springframework.test.context.DynamicPropertySource
    static void s3(org.springframework.test.context.DynamicPropertyRegistry r) {
        r.add("docrefinery.s3.endpoint", () -> "http://" + RUSTFS.getHost() + ":" + RUSTFS.getMappedPort(9000));
        r.add("docrefinery.s3.access-key", () -> "it-access");
        r.add("docrefinery.s3.secret-key", () -> "it-secret-key");
        r.add("docrefinery.s3.bucket", () -> "docrefinery-it");
    }

    /** 輸入。 */
    public record ToyInput(String question) {
    }

    /** 分析結果：是否缺條件。 */
    public record ToyAnalysis(String question, boolean ambiguous) {
    }

    /** 檢索結果（只在不缺條件時產生）。 */
    public record ToyRetrieved(String question, String context) {
    }

    /** 反問（缺條件時產生）。 */
    public record ToyClarification(String ask) {
    }

    /** 最終結果：回答或反問擇一。 */
    public record ToyOutcome(String answer, String clarification) {
    }

    /** 玩具 agent：analyze → (retrieve | clarify) → finish。 */
    @Agent(description = "兩種結果的概念驗證")
    public static class ToyAgent {

        @Action
        public ToyAnalysis analyze(ToyInput in) {
            return new ToyAnalysis(in.question(), in.question().contains("?"));
        }

        /** 不缺條件才檢索；缺條件時回 null（不放上黑板）。 */
        @Action
        public ToyRetrieved retrieve(ToyAnalysis a) {
            return a.ambiguous() ? null : new ToyRetrieved(a.question(), "內容");
        }

        @Action
        public ToyClarification clarify(ToyAnalysis a) {
            return a.ambiguous() ? new ToyClarification("請指定年份") : null;
        }

        /** 分支一：有檢索結果 → 回答。 */
        @AchievesGoal(description = "回答")
        @Action
        public ToyOutcome answer(ToyRetrieved retrieved) {
            return new ToyOutcome("依據「" + retrieved.context() + "」回答", null);
        }

        /** 分支二：缺條件 → 反問。 */
        @AchievesGoal(description = "反問")
        @Action
        public ToyOutcome ask(ToyClarification clarification) {
            return new ToyOutcome(null, clarification.ask());
        }
    }

    @TestConfiguration
    static class ToyConfig {
        @org.springframework.context.annotation.Bean
        ToyAgent toyAgent() {
            return new ToyAgent();
        }
    }

    @Autowired
    AgentPlatform platform;

    @Test
    void endsWithAnswerOrClarification() {
        ToyOutcome answer = AgentInvocation.create(platform, ToyOutcome.class).invoke(new ToyInput("勞參率"));
        System.out.println("TOY answer=" + answer);
        ToyOutcome ask = AgentInvocation.create(platform, ToyOutcome.class).invoke(new ToyInput("勞參率?"));
        System.out.println("TOY ask=" + ask);
        assertThat(answer.answer()).contains("內容");
        assertThat(ask.clarification()).isEqualTo("請指定年份");
    }
}
