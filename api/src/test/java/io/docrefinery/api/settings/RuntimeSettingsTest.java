package io.docrefinery.api.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.docrefinery.api.config.AiProperties;
import io.docrefinery.api.config.DocrefineryProperties;
import io.docrefinery.storage.setting.SettingAudit;
import io.docrefinery.storage.setting.SettingStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.util.unit.DataSize;

/**
 * 執行期設定：取值順序（專案 → 全域 → 設定檔預設）、型別與範圍檢查、範圍限制、稽核還原。
 */
class RuntimeSettingsTest {

    private static final Instant NOW = Instant.parse("2026-11-07T00:00:00Z");
    private static final UUID PROJECT = UUID.fromString("00000000-0000-0000-0000-0000000000aa");
    private final SettingStore store = mock(SettingStore.class);
    private RuntimeSettings settings;

    @BeforeEach
    void setUp() {
        Binder binder = new Binder(new MapConfigurationPropertySource(Map.of("docrefinery.search.min-score", "0.35")));
        DocrefineryProperties props = binder.bindOrCreate("docrefinery", Bindable.of(DocrefineryProperties.class));
        AiProperties ai = binder.bindOrCreate("docrefinery.ai", Bindable.of(AiProperties.class));
        settings = new RuntimeSettings(new SettingsRegistry(props, ai, DataSize.ofMegabytes(200)), store,
                Clock.fixed(NOW, ZoneOffset.UTC), "default");
        when(store.values("default", null)).thenReturn(Map.of());
        when(store.values("default", PROJECT)).thenReturn(Map.of());
    }

    @Test
    void resolvesProjectThenGlobalThenDefault() {
        assertThat(settings.getDouble("search.min-score", PROJECT)).isEqualTo(0.35);
        assertThat(settings.source("search.min-score", PROJECT)).isEqualTo(SettingSource.DEFAULT);

        when(store.values("default", null)).thenReturn(Map.of("search.min-score", "0.4"));
        assertThat(settings.getDouble("search.min-score", PROJECT)).isEqualTo(0.4);
        assertThat(settings.source("search.min-score", PROJECT)).isEqualTo(SettingSource.GLOBAL);

        when(store.values("default", PROJECT)).thenReturn(Map.of("search.min-score", "0.2"));
        assertThat(settings.getDouble("search.min-score", PROJECT)).isEqualTo(0.2);
        assertThat(settings.source("search.min-score", PROJECT)).isEqualTo(SettingSource.PROJECT);
        // 全域查詢不受專案覆寫影響
        assertThat(settings.getDouble("search.min-score", null)).isEqualTo(0.4);
    }

    @Test
    void validatesTypeAndRange() {
        assertThatThrownBy(() -> settings.set("search.min-score", null, "1.5", "a"))
                .isInstanceOf(InvalidSettingException.class).hasMessageContaining("0");
        assertThatThrownBy(() -> settings.set("search.min-hits", null, "三", "a"))
                .isInstanceOf(InvalidSettingException.class);
        assertThatThrownBy(() -> settings.set("ai.llm.synthesis-effort", null, "extreme", "a"))
                .isInstanceOf(InvalidSettingException.class).hasMessageContaining("minimal");
        // 上傳上限不得超過 multipart 硬上限（200MB）
        assertThatThrownBy(() -> settings.set("upload.max-pdf-size", null, "300MB", "a"))
                .isInstanceOf(InvalidSettingException.class).hasMessageContaining("200MB");
        assertThatThrownBy(() -> settings.set("no.such.key", null, "1", "a"))
                .isInstanceOf(UnknownSettingException.class);
        verify(store, never()).upsert(any(), any(), any(), any(), any(), any());
    }

    /** 切塊參數只能全域：切塊依內容在專案間共用，不能依專案不同。 */
    @Test
    void globalOnlyKeyRejectsProjectOverride() {
        assertThatThrownBy(() -> settings.set("chunk.max-chars", PROJECT, "600", "a"))
                .isInstanceOf(InvalidSettingException.class).hasMessageContaining("全域");
        assertThatThrownBy(() -> settings.set("ai.max-retries", PROJECT, "2", "a"))
                .isInstanceOf(InvalidSettingException.class);
    }

    @Test
    void storesNormalizedValue() {
        settings.set("search.min-score", PROJECT, " 0.30 ", "王小明");
        settings.set("chunk.table-note-prefixes", null, "資料來源, 註 ,單位", "王小明");

        verify(store).upsert("default", PROJECT, "search.min-score", "0.3", "王小明", NOW);
        verify(store).upsert("default", null, "chunk.table-note-prefixes", "資料來源,註,單位", "王小明", NOW);
    }

    @Test
    void typedOptions() {
        when(store.values("default", null)).thenReturn(Map.of("ai.retry-backoff", "2s", "chunk.table-note-prefixes", "註,資料來源",
                "worker.enabled", "false"));

        assertThat(settings.retryPolicy().initialBackoff()).isEqualTo(Duration.ofSeconds(2));
        assertThat(settings.chunkerOptions().tableNotePrefixes()).containsExactly("註", "資料來源");
        assertThat(settings.workerEnabled()).isFalse();
        assertThat(settings.searchOptions(PROJECT).minScore()).isEqualTo(0.35);
    }

    /** 還原：把該筆稽核的舊值寫回同一範圍；舊值為預設（null）則重設。 */
    @Test
    void revertRestoresOldValueInSameScope() {
        UUID a1 = UUID.randomUUID();
        UUID a2 = UUID.randomUUID();
        when(store.audit(a1)).thenReturn(Optional.of(new SettingAudit(a1, PROJECT, "search.min-score", "0.25", "0.3", "x", NOW)));
        when(store.audit(a2)).thenReturn(Optional.of(new SettingAudit(a2, null, "search.rerank", null, "false", "x", NOW)));

        settings.revert(a1, "王小明");
        settings.revert(a2, "王小明");

        verify(store).upsert("default", PROJECT, "search.min-score", "0.25", "王小明", NOW);
        verify(store).reset("default", null, "search.rerank", "王小明", NOW);
    }

    @Test
    void effectiveListsEveryDefinitionWithSource() {
        when(store.values("default", null)).thenReturn(Map.of("search.rerank", "false"));

        List<EffectiveSetting> all = settings.effective(PROJECT);

        assertThat(all).extracting(EffectiveSetting::key).contains("classify.review-threshold", "chunk.max-chars",
                "worker.enabled");
        assertThat(all).filteredOn(e -> e.key().equals("search.rerank")).singleElement()
                .satisfies(e -> {
                    assertThat(e.value()).isEqualTo("false");
                    assertThat(e.source()).isEqualTo(SettingSource.GLOBAL);
                    assertThat(e.defaultValue()).isEqualTo("true");
                    assertThat(e.projectOverridable()).isTrue();
                });
        verify(store).values(eq("default"), eq(PROJECT));
    }

    /** 行政區資料來源是單一網址：逗號不拆、須為 http(s)。 */
    @Test
    void regionSourceUrlIsSingleUrl() {
        SettingsRegistry registry = new SettingsRegistry(
                new Binder(new MapConfigurationPropertySource(Map.of())).bindOrCreate("docrefinery",
                        Bindable.of(DocrefineryProperties.class)),
                new Binder(new MapConfigurationPropertySource(Map.of())).bindOrCreate("docrefinery.ai",
                        Bindable.of(AiProperties.class)),
                DataSize.ofMegabytes(200));
        SettingsRegistry.Definition d = registry.find("dictionary.region-source-url").orElseThrow();
        assertThat(d.type()).isEqualTo(SettingType.URL);
        assertThat(registry.normalize(d, " https://api.nlsc.gov.tw/other?a=1,2 ")).isEqualTo("https://api.nlsc.gov.tw/other?a=1,2");
        assertThatThrownBy(() -> registry.normalize(d, "ftp://x")).isInstanceOf(InvalidSettingException.class);
        assertThatThrownBy(() -> registry.normalize(d, "not a url")).isInstanceOf(InvalidSettingException.class);
    }
}
