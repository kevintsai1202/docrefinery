package io.docrefinery.api.project;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.docrefinery.api.config.DocrefineryProperties;
import io.docrefinery.api.project.ProjectService.TopicView;
import io.docrefinery.storage.chunk.ChunkTopicStore;
import io.docrefinery.storage.project.ProjectEntity;
import io.docrefinery.storage.project.ProjectRepository;
import io.docrefinery.storage.project.ProjectTopicEntity;
import io.docrefinery.storage.project.ProjectTopicRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

/**
 * 儲存議題時，只有議題內容（名稱或說明）真的改變才重新歸類；只改順序或原樣儲存不重送 Jev。
 */
class ProjectServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-07T00:00:00Z");
    private final ProjectRepository projects = mock(ProjectRepository.class);
    private final ProjectTopicRepository topics = mock(ProjectTopicRepository.class);
    private final ChunkTopicStore chunkTopics = mock(ChunkTopicStore.class);
    private ProjectService service;
    private final ProjectEntity project = ProjectEntity.of("default", "p", "gov-statistics", NOW);

    @BeforeEach
    void setUp() {
        DocrefineryProperties props = new Binder(new MapConfigurationPropertySource())
                .bindOrCreate("docrefinery", Bindable.of(DocrefineryProperties.class));
        service = new ProjectService(projects, topics, mock(ProfileCatalog.class), chunkTopics,
                Clock.fixed(NOW, ZoneOffset.UTC), props);
        when(projects.findByIdAndTenantId(any(), any())).thenReturn(Optional.of(project));
        when(topics.findByProjectIdOrderByOrdinalAsc(any())).thenReturn(List.of(
                ProjectTopicEntity.of(project.getId(), "交通", "道路", "AI", 0, NOW),
                ProjectTopicEntity.of(project.getId(), "長期照顧", null, "USER", 1, NOW)));
    }

    @Test
    void unchangedTopicsDoNotReclassify() {
        service.replaceTopics(project.getId(), List.of(
                new TopicView("長期照顧", "", "USER"), new TopicView("交通", " 道路 ", "AI")));

        verify(chunkTopics, never()).resetProject(any());
    }

    @Test
    void changedDescriptionReclassifies() {
        service.replaceTopics(project.getId(), List.of(
                new TopicView("交通", "道路、捷運", "AI"), new TopicView("長期照顧", null, "USER")));

        verify(chunkTopics).resetProject(project.getId());
    }

    @Test
    void addedTopicReclassifies() {
        service.replaceTopics(project.getId(), List.of(new TopicView("交通", "道路", "AI"),
                new TopicView("長期照顧", null, "USER"), new TopicView("教育", null, "USER")));

        verify(chunkTopics).resetProject(project.getId());
    }
}
