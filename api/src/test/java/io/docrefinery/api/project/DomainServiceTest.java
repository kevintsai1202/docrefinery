package io.docrefinery.api.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.docrefinery.core.profile.DomainProfile;
import io.docrefinery.core.profile.TopicDefinition;
import io.docrefinery.storage.domain.DomainProfileStore;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 領域設定頁：內建（YAML）唯讀，自訂領域可新增、修改、刪除；目錄（ProfileCatalog）同時看得到兩種。 */
class DomainServiceTest {

    @TempDir
    Path dir;

    /** 假的資料表（記憶體） */
    private final List<DomainProfileStore.Row> rows = new ArrayList<>();
    private DomainProfileStore store;
    private ProfileCatalog catalog;
    private DomainService service;

    @BeforeEach
    void setUp() throws IOException {
        Files.writeString(dir.resolve("gov.yaml"), "id: gov-statistics\nname: 政府統計報告\n");
        catalog = ProfileCatalog.load(dir);
        store = mock(DomainProfileStore.class);
        when(store.list()).thenAnswer(i -> List.copyOf(rows));
        when(store.find(any())).thenAnswer(i -> rows.stream().filter(r -> r.id().equals(i.getArgument(0))).findFirst());
        org.mockito.Mockito.doAnswer(i -> {
            DomainProfileStore.Row r = i.getArgument(0);
            rows.removeIf(x -> x.id().equals(r.id()));
            rows.add(r);
            return null;
        }).when(store).save(any());
        service = new DomainService(catalog, store, null, Clock.fixed(Instant.parse("2026-11-10T00:00:00Z"), ZoneOffset.UTC));
    }

    @Test
    void 新增自訂領域後目錄看得到並記下表格範本來源() {
        DomainService.DomainView v = service.create(new DomainService.DomainInput("醫院年報", "醫院的年度統計",
                List.of(new TopicDefinition("門診", "門診人次")), "gov-statistics"));
        assertThat(v.id()).startsWith("custom-");
        assertThat(v.builtin()).isFalse();
        DomainProfile p = catalog.find(v.id()).orElseThrow();
        assertThat(p.name()).isEqualTo("醫院年報");
        assertThat(p.seedTopics()).containsExactly(new TopicDefinition("門診", "門診人次"));
        assertThat(catalog.templateDomain(v.id())).isEqualTo("gov-statistics");
        assertThat(catalog.templateDomain("gov-statistics")).isEqualTo("gov-statistics");
        assertThat(service.list()).extracting(DomainService.DomainView::name).containsExactly("政府統計報告", "醫院年報");
        assertThat(service.list().get(0).builtin()).isTrue();
    }

    @Test
    void 新增與修改後通知_設定頁據此登記表格規則() {
        List<String> got = new ArrayList<>();
        service.onSaved(v -> got.add(v.name() + "/" + v.baseDomain()));
        String id = service.create(new DomainService.DomainInput("醫院年報", null, List.of(), "gov-statistics")).id();
        service.update(id, new DomainService.DomainInput("醫院年度報告", null, List.of(), null));
        assertThat(got).containsExactly("醫院年報/gov-statistics", "醫院年度報告/null");
    }

    @Test
    void 名稱必填_範本來源要是已知領域_不能和其他領域同名() {
        assertThatThrownBy(() -> service.create(new DomainService.DomainInput(" ", null, List.of(), null)))
                .isInstanceOf(ProjectService.InvalidInputException.class);
        assertThatThrownBy(() -> service.create(new DomainService.DomainInput("X", null, List.of(), "nope")))
                .isInstanceOf(ProjectService.InvalidInputException.class);
        assertThatThrownBy(() -> service.create(new DomainService.DomainInput("政府統計報告", null, List.of(), null)))
                .isInstanceOf(ProjectService.DuplicateNameException.class);
    }

    @Test
    void 內建領域不能修改或刪除() {
        assertThatThrownBy(() -> service.update("gov-statistics", new DomainService.DomainInput("改", null, List.of(), null)))
                .isInstanceOf(ProjectService.InvalidInputException.class);
        assertThatThrownBy(() -> service.delete("gov-statistics")).isInstanceOf(ProjectService.InvalidInputException.class);
    }

    @Test
    void 修改自訂領域_有專案在用時不能刪() {
        String id = service.create(new DomainService.DomainInput("醫院年報", null, List.of(), null)).id();
        service.update(id, new DomainService.DomainInput("醫院年度報告", "說明", List.of(), null));
        assertThat(catalog.find(id).orElseThrow().name()).isEqualTo("醫院年度報告");
        when(store.projectsUsing(id)).thenReturn(2);
        assertThatThrownBy(() -> service.delete(id)).isInstanceOf(DomainService.InUseException.class);
        verify(store, never()).delete(id);
        when(store.projectsUsing(id)).thenReturn(0);
        service.delete(id);
        verify(store).delete(id);
    }

    @Test
    void 修改不存在的領域丟找不到() {
        when(store.find("custom-x")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.update("custom-x", new DomainService.DomainInput("a", null, List.of(), null)))
                .isInstanceOf(java.util.NoSuchElementException.class);
    }
}
