package io.docrefinery.pipeline.classify;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.docrefinery.core.profile.TopicDefinition;
import io.docrefinery.llm.audit.AiCallException;
import io.docrefinery.llm.jev.JevAnswer;
import io.docrefinery.llm.jev.JevClient;
import io.docrefinery.llm.jev.JevQuestion;
import io.docrefinery.storage.chunk.ChunkTopicRow;
import io.docrefinery.storage.chunk.StoredChunk;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * 切塊議題歸類：每個切塊一題 Jev Choice（專案議題＋「其他」）；歸「其他」或信心低於門檻的標為待審。
 */
class ChunkClassifierTest {

    private final JevClient jev = mock(JevClient.class);
    private final ChunkClassifier classifier = new ChunkClassifier(jev, 0.6, 50);
    private final UUID docId = UUID.fromString("00000000-0000-0000-0000-00000000000d");
    private final List<TopicDefinition> topics = List.of(new TopicDefinition("交通", "道路、捷運"),
            new TopicDefinition("長期照顧", null));

    @Test
    @SuppressWarnings("unchecked")
    void classifiesEachChunkAndFlagsReview() {
        StoredChunk a = chunk(0, "捷運環狀線通車。");
        StoredChunk b = chunk(1, "天氣晴。");
        StoredChunk c = chunk(2, "長照據點與交通接送。");
        when(jev.ask(eq("classify-topic"), anyMap(), anyMap(), eq("document:" + docId))).thenAnswer(inv -> {
            Map<String, Object> state = inv.getArgument(1);
            String content = (String) state.get("content");
            JevAnswer ans = content.startsWith("捷運") ? choice("交通", 0.95)
                    : content.startsWith("天氣") ? choice("其他", 0.9) : choice("長期照顧", 0.4);
            return Map.of("topic", ans);
        });

        List<ChunkTopicRow> rows = classifier.classify(docId, List.of(a, b, c), topics);

        assertThat(rows).extracting(ChunkTopicRow::chunkId).containsExactly(a.id(), b.id(), c.id());
        assertThat(rows).extracting(ChunkTopicRow::topic).containsExactly("交通", "其他", "長期照顧");
        // 歸「其他」→ 待審；信心 0.4 < 0.6 → 待審
        assertThat(rows).extracting(ChunkTopicRow::needsReview).containsExactly(false, true, true);
        assertThat(rows.getFirst().probabilities()).containsEntry("交通", 0.95);
    }

    /** 選項：專案議題（說明作判斷依據，沒有說明用名稱）＋「其他」；送出標題路徑與截斷後的內容。 */
    @Test
    @SuppressWarnings("unchecked")
    void buildsQuestionWithOtherAndTruncatesContent() {
        when(jev.ask(any(), anyMap(), anyMap(), any())).thenReturn(Map.of("topic", choice("交通", 1.0)));

        classifier.classify(docId, List.of(chunk(0, "字".repeat(80))), topics);

        ArgumentCaptor<Map<String, Object>> state = ArgumentCaptor.forClass(Map.class);
        ArgumentCaptor<Map<String, JevQuestion>> questions = ArgumentCaptor.forClass(Map.class);
        org.mockito.Mockito.verify(jev).ask(eq("classify-topic"), state.capture(), questions.capture(), any());
        assertThat(((String) state.getValue().get("content"))).hasSize(50);
        assertThat(state.getValue().get("heading_path")).isEqualTo("壹、就業 > 交通");
        JevQuestion.Choice q = (JevQuestion.Choice) questions.getValue().get("topic");
        assertThat(q.criteria()).containsExactly(
                Map.entry("交通", "道路、捷運"), Map.entry("長期照顧", "長期照顧"),
                Map.entry(ChunkClassifier.OTHER, "不屬於以上任何議題"));
        assertThat(q.instructions()).contains("`content`").contains("`heading_path`");
    }

    /** 任一切塊失敗（重試用盡）整份失敗，交給 worker 標記 FAILED。 */
    @Test
    void failureOfAnyChunkFailsDocument() {
        when(jev.ask(any(), anyMap(), anyMap(), any())).thenThrow(new AiCallException("HTTP 503", true));

        assertThatThrownBy(() -> classifier.classify(docId, List.of(chunk(0, "x")), topics))
                .isInstanceOf(AiCallException.class);
    }

    @Test
    void noChunksNoCalls() {
        assertThat(classifier.classify(docId, List.of(), topics)).isEmpty();
    }

    private static StoredChunk chunk(int ordinal, String content) {
        return new StoredChunk(UUID.randomUUID(), ordinal, "TEXT", content, List.of("壹、就業", "交通"), 1);
    }

    private static JevAnswer.Choice choice(String topic, double confidence) {
        return new JevAnswer.Choice(topic, confidence, Map.of(topic, confidence));
    }
}
