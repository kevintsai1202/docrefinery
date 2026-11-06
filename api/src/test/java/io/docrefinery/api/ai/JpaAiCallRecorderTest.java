package io.docrefinery.api.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import io.docrefinery.llm.audit.AiCallRecord;
import io.docrefinery.storage.ai.AiCallLogEntity;
import io.docrefinery.storage.ai.AiCallLogRepository;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * llm 的稽核紀錄轉存到 storage 的 ai_call_log。
 */
class JpaAiCallRecorderTest {

    @Test
    void mapsRecordToEntity() {
        AiCallLogRepository repo = mock(AiCallLogRepository.class);
        Instant now = Instant.parse("2026-11-06T01:02:03Z");

        new JpaAiCallRecorder(repo).record(new AiCallRecord("default", "typesafe", "jev-1.14.0", "classify-topic",
                "doc-1", "f".repeat(64), 100, 20, null, null, 521, 72, null, AiCallRecord.Status.FAILED, "HTTP 500",
                1200L, now));

        ArgumentCaptor<AiCallLogEntity> saved = ArgumentCaptor.forClass(AiCallLogEntity.class);
        verify(repo).save(saved.capture());
        AiCallLogEntity e = saved.getValue();
        assertThat(e.getProvider()).isEqualTo("typesafe");
        assertThat(e.getPurpose()).isEqualTo("classify-topic");
        assertThat(e.getCorrelationId()).isEqualTo("doc-1");
        assertThat(e.getPromptTokens()).isEqualTo(521);
        assertThat(e.getStatus()).isEqualTo("FAILED");
        assertThat(e.getError()).isEqualTo("HTTP 500");
        assertThat(e.getCreatedAt()).isEqualTo(now);
    }

    /** 過長的錯誤訊息截斷，避免單筆紀錄過大。 */
    @Test
    void truncatesLongError() {
        AiCallLogRepository repo = mock(AiCallLogRepository.class);

        new JpaAiCallRecorder(repo).record(new AiCallRecord("default", "meta", "m", "p", null, "0".repeat(64), 0, 0,
                null, null, null, null, null, AiCallRecord.Status.FAILED, "x".repeat(10_000), 1L, Instant.now()));

        ArgumentCaptor<AiCallLogEntity> saved = ArgumentCaptor.forClass(AiCallLogEntity.class);
        verify(repo).save(saved.capture());
        assertThat(saved.getValue().getError()).hasSize(2000);
        verify(repo).save(any());
    }
}
