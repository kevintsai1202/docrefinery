package io.docrefinery.api.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import io.docrefinery.api.config.DocrefineryProperties;
import io.docrefinery.api.project.ProjectService;
import io.docrefinery.pipeline.search.TieredSearch;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * 檢索 API 的前置檢查：沒有向量模型 503、空白查詢 400。
 */
class SearchControllerTest {

    private final DocrefineryProperties props = new Binder(new MapConfigurationPropertySource())
            .bindOrCreate("docrefinery", Bindable.of(DocrefineryProperties.class));

    @Test
    @SuppressWarnings("unchecked")
    void withoutEmbedderReturns503() {
        SearchController c = new SearchController((ObjectProvider<TieredSearch>) mock(ObjectProvider.class),
                mock(ProjectService.class), props, mock(io.docrefinery.api.settings.RuntimeSettings.class),
                mock(io.docrefinery.storage.table.TableFactStore.class));

        assertThatThrownBy(() -> c.search("捷運", null, List.of(), 10))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }

    @Test
    @SuppressWarnings("unchecked")
    void blankQueryIs400() {
        SearchController c = new SearchController((ObjectProvider<TieredSearch>) mock(ObjectProvider.class),
                mock(ProjectService.class), props, mock(io.docrefinery.api.settings.RuntimeSettings.class),
                mock(io.docrefinery.storage.table.TableFactStore.class));

        assertThatThrownBy(() -> c.search("  ", null, List.of(), 10))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
    }
}
