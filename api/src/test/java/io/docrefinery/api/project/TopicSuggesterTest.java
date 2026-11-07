package io.docrefinery.api.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.docrefinery.core.profile.DomainProfile;
import io.docrefinery.core.profile.TopicDefinition;
import io.docrefinery.llm.chat.LlmGateway;
import io.docrefinery.llm.chat.ModelRole;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * AI 建議議題：提示詞含領域說明與預設議題；回傳清理過（去空白、去重、限制數量）的清單。
 */
class TopicSuggesterTest {

    private final LlmGateway gateway = mock(LlmGateway.class);
    private final TopicSuggester suggester = new TopicSuggester(gateway);
    private final DomainProfile gov = new DomainProfile("gov-statistics", "政府統計報告", "各部會統計報告",
            List.of(new TopicDefinition("長期照顧", "長照服務")));

    @Test
    void promptsWithDomainAndSeedsAndCleansResult() {
        UUID projectId = UUID.randomUUID();
        when(gateway.structured(eq(ModelRole.SYNTHESIS), eq("suggest-topics"), anyString(),
                eq(TopicSuggester.Suggestions.class), eq("project:" + projectId)))
                .thenReturn(new TopicSuggester.Suggestions(List.of(
                        new TopicDefinition(" 長期照顧 ", "長照服務與據點"),
                        new TopicDefinition("長期照顧", "重複"),
                        new TopicDefinition("", "空名稱"),
                        new TopicDefinition("其他", "保留名稱，應濾掉"),
                        new TopicDefinition("交通", "道路、捷運"))));

        List<TopicDefinition> topics = suggester.suggest(gov, projectId, "北北基桃比較");

        assertThat(topics).extracting(TopicDefinition::name).containsExactly("長期照顧", "交通");
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(gateway).structured(any(), any(), prompt.capture(), any(), any());
        assertThat(prompt.getValue()).contains("政府統計報告", "各部會統計報告", "長期照顧", "北北基桃比較");
    }

    @Test
    void capsNumberOfTopics() {
        List<TopicDefinition> many = java.util.stream.IntStream.range(0, 50)
                .mapToObj(i -> new TopicDefinition("議題" + i, null)).toList();
        when(gateway.structured(any(), any(), any(), eq(TopicSuggester.Suggestions.class), any()))
                .thenReturn(new TopicSuggester.Suggestions(many));

        assertThat(suggester.suggest(gov, UUID.randomUUID(), "p")).hasSize(TopicSuggester.MAX_SUGGESTIONS);
    }
}
