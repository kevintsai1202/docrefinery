package io.docrefinery.api.web;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import io.docrefinery.api.project.ProfileCatalog;
import io.docrefinery.api.project.ProjectService;
import io.docrefinery.api.project.TopicSuggester;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * 沒有 LLM 金鑰（沒有 TopicSuggester Bean）時，AI 建議議題回 503 並說明原因。
 */
class ProjectControllerTest {

    @Test
    @SuppressWarnings("unchecked")
    void suggestionsWithoutLlmReturn503() {
        ProjectController c = new ProjectController(mock(ProjectService.class), mock(ProfileCatalog.class),
                (ObjectProvider<TopicSuggester>) mock(ObjectProvider.class),
                mock(io.docrefinery.storage.chunk.ChunkTopicStore.class),
                mock(io.docrefinery.storage.summary.TopicSummaryStore.class),
                mock(io.docrefinery.api.settings.RuntimeSettings.class));

        assertThatThrownBy(() -> c.suggest(UUID.randomUUID()))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> org.assertj.core.api.Assertions.assertThat(e.getStatusCode())
                                .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE))
                .hasMessageContaining("API_KEY");
    }
}
