package io.docrefinery.api.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.docrefinery.core.embedding.TextEmbedder;
import io.docrefinery.llm.chat.AuditingChatModel;
import io.docrefinery.llm.chat.LlmGateway;
import io.docrefinery.llm.jev.JevClient;
import io.docrefinery.storage.ai.AiCallLogRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/**
 * AI Bean 的條件組裝：金鑰空白不建立（新 clone、CI 沒有 .env 時應用仍可啟動），有金鑰才建立。
 * 只建 Bean、不發出網路請求。
 */
class AiConfigTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties({DocrefineryProperties.class, AiProperties.class})
    static class Props {
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(Props.class, AiConfig.class)
            .withBean(AiCallLogRepository.class, () -> mock(AiCallLogRepository.class));

    @Test
    void blankKeysCreateNoAiBeans() {
        runner.withPropertyValues("docrefinery.ai.llm.api-key=", "docrefinery.ai.jev.api-key=",
                "docrefinery.ai.voyage.api-key=").run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    assertThat(ctx).doesNotHaveBean(AuditingChatModel.class);
                    assertThat(ctx).doesNotHaveBean(LlmGateway.class);
                    assertThat(ctx).doesNotHaveBean(JevClient.class);
                    assertThat(ctx).doesNotHaveBean(TextEmbedder.class);
                });
    }

    @Test
    void keysCreateAiBeans() {
        runner.withPropertyValues("docrefinery.ai.llm.api-key=k1", "docrefinery.ai.jev.api-key=k2",
                "docrefinery.ai.voyage.api-key=k3").run(ctx -> {
                    assertThat(ctx).hasSingleBean(LlmGateway.class);
                    assertThat(ctx).hasSingleBean(JevClient.class);
                    assertThat(ctx.getBean(TextEmbedder.class).modelId()).isEqualTo("voyage:voyage-4");
                    assertThat(ctx.getBean(TextEmbedder.class).dimensions()).isEqualTo(1024);
                });
    }
}
