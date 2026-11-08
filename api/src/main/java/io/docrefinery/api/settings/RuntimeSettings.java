package io.docrefinery.api.settings;

import io.docrefinery.llm.audit.RetryPolicy;
import io.docrefinery.llm.chat.ModelRole;
import io.docrefinery.pipeline.chunk.ChunkerOptions;
import io.docrefinery.pipeline.search.SearchOptions;
import io.docrefinery.pipeline.summary.SummaryOptions;
import io.docrefinery.storage.setting.SettingAudit;
import io.docrefinery.storage.setting.SettingStore;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.util.unit.DataSize;

/**
 * 執行期設定：取值順序為專案覆寫 → 全域（介面設定）→ 設定檔預設。每次讀取都查資料庫，改了立即生效。
 * 背景 worker 與 API 在每次處理時向這裡取值，不在建立元件時固定。
 */
public class RuntimeSettings {

    private final SettingsRegistry registry;
    private final SettingStore store;
    private final Clock clock;
    private final String tenant;

    public RuntimeSettings(SettingsRegistry registry, SettingStore store, Clock clock, String tenant) {
        this.registry = registry;
        this.store = store;
        this.clock = clock;
        this.tenant = tenant;
    }

    // ---- 讀取 ----

    /** 生效值（字串）。 */
    public String raw(String key, UUID projectId) {
        SettingsRegistry.Definition d = definition(key);
        if (projectId != null && d.projectOverridable()) {
            String v = store.values(tenant, projectId).get(key);
            if (v != null) {
                return v;
            }
        }
        String g = store.values(tenant, null).get(key);
        return g != null ? g : d.defaultValue();
    }

    /** 生效值的來源。 */
    public SettingSource source(String key, UUID projectId) {
        SettingsRegistry.Definition d = definition(key);
        if (projectId != null && d.projectOverridable() && store.values(tenant, projectId).containsKey(key)) {
            return SettingSource.PROJECT;
        }
        return store.values(tenant, null).containsKey(key) ? SettingSource.GLOBAL : SettingSource.DEFAULT;
    }

    public double getDouble(String key, UUID projectId) {
        return Double.parseDouble(raw(key, projectId));
    }

    public int getInt(String key, UUID projectId) {
        return Integer.parseInt(raw(key, projectId));
    }

    public boolean getBool(String key, UUID projectId) {
        return Boolean.parseBoolean(raw(key, projectId));
    }

    /** 某範圍內所有設定的生效值（設定頁用）；projectId 為 null 表示全域。 */
    public List<EffectiveSetting> effective(UUID projectId) {
        Map<String, String> global = store.values(tenant, null);
        Map<String, String> project = projectId == null ? Map.of() : store.values(tenant, projectId);
        List<EffectiveSetting> out = new ArrayList<>();
        for (SettingsRegistry.Definition d : registry.all()) {
            String value;
            SettingSource src;
            if (projectId != null && d.projectOverridable() && project.containsKey(d.key())) {
                value = project.get(d.key());
                src = SettingSource.PROJECT;
            } else if (global.containsKey(d.key())) {
                value = global.get(d.key());
                src = SettingSource.GLOBAL;
            } else {
                value = d.defaultValue();
                src = SettingSource.DEFAULT;
            }
            out.add(new EffectiveSetting(d.key(), d.group(), d.label(), d.description(), d.effect(), d.type(), value,
                    d.defaultValue(), src, d.projectOverridable(), d.min(), d.max(), d.options()));
        }
        return out;
    }

    // ---- 修改 ----

    /**
     * 設定值（全域或專案覆寫），留稽核。
     *
     * @throws UnknownSettingException 沒有這個鍵
     * @throws InvalidSettingException 型別、範圍不符，或對只能全域的設定做專案覆寫
     */
    public void set(String key, UUID projectId, String value, String actor) {
        SettingsRegistry.Definition d = definition(key);
        if (projectId != null && !d.projectOverridable()) {
            throw new InvalidSettingException(d.label() + " 只能設定全域值（" + d.description() + "）");
        }
        store.upsert(tenant, projectId, key, registry.normalize(d, value), actor(actor), clock.instant());
    }

    /** 重設為上一層的值（專案 → 全域；全域 → 設定檔預設），留稽核。 */
    public void reset(String key, UUID projectId, String actor) {
        definition(key);
        store.reset(tenant, projectId, key, actor(actor), clock.instant());
    }

    /** 還原某筆修改：把該筆的舊值寫回同一範圍（舊值是預設則重設）。 */
    public void revert(UUID auditId, String actor) {
        SettingAudit a = store.audit(auditId).orElseThrow(() -> new UnknownSettingException("修改紀錄 " + auditId));
        if (a.oldValue() == null) {
            reset(a.key(), a.projectId(), actor);
        } else {
            set(a.key(), a.projectId(), a.oldValue(), actor);
        }
    }

    public List<SettingAudit> history(String key) {
        definition(key);
        return store.history(tenant, key);
    }

    public List<SettingAudit> recent(int limit) {
        return store.recent(tenant, limit);
    }

    public List<SettingsRegistry.Definition> definitions() {
        return registry.all();
    }

    // ---- 給各元件的選項 ----

    public ChunkerOptions chunkerOptions() {
        return new ChunkerOptions(getInt("chunk.max-chars", null),
                Arrays.asList(raw("chunk.table-note-prefixes", null).split(",")),
                getBool("chunk.table-summary-only", null));
    }

    public SearchOptions searchOptions(UUID projectId) {
        return new SearchOptions(getInt("search.min-hits", projectId), getDouble("search.min-score", projectId),
                getBool("search.rerank", projectId), getInt("search.rerank-candidates", projectId));
    }

    public int searchCandidates() {
        return getInt("search.candidates", null);
    }

    public SummaryOptions summaryOptions(UUID projectId) {
        return new SummaryOptions(getInt("summary.max-input-chars", projectId), getInt("summary.max-points", projectId),
                getInt("summary.max-source-chars-support", projectId), getDouble("summary.support-threshold", projectId));
    }

    /** 章節與文件摘要選項（全域：摘要屬於解析結果，專案間共用）。 */
    public io.docrefinery.pipeline.digest.DigestOptions digestOptions() {
        return new io.docrefinery.pipeline.digest.DigestOptions(getInt("digest.section-depth", null),
                getInt("digest.max-input-chars", null), getInt("digest.min-source-chars", null),
                getInt("digest.concurrency", null), getBool("digest.quality-check", null),
                getDouble("digest.support-threshold", null), getDouble("digest.coverage-threshold", null),
                getInt("digest.max-judge-chars", null), getBool("digest.rewrite", null));
    }

    /** RAG 檢索選項（專案可覆寫）。 */
    public io.docrefinery.pipeline.retrieval.RetrievalOptions retrievalOptions(UUID projectId) {
        return new io.docrefinery.pipeline.retrieval.RetrievalOptions(getBool("retrieval.keywords", projectId),
                getBool("retrieval.use-digests", projectId), getDouble("retrieval.vector-min-score", projectId),
                getInt("retrieval.max-candidates", projectId),
                io.docrefinery.pipeline.retrieval.RetrievalOptions.Filter.valueOf(raw("retrieval.filter", projectId)),
                getDouble("retrieval.jev-threshold", projectId), getDouble("retrieval.rerank-threshold", projectId),
                getInt("retrieval.rerank-keep", projectId),
                io.docrefinery.pipeline.retrieval.RetrievalOptions.Expansion.valueOf(raw("retrieval.expansion", projectId)),
                getInt("retrieval.token-budget", projectId), getInt("retrieval.per-document", projectId),
                getInt("retrieval.multi-doc-threshold", projectId));
    }

    public double reviewThreshold(UUID projectId) {
        return getDouble("classify.review-threshold", projectId);
    }

    public RetryPolicy retryPolicy() {
        return RetryPolicy.of(getInt("ai.max-retries", null), DurationStyle.detectAndParse(raw("ai.retry-backoff", null)));
    }

    public Map<ModelRole, String> efforts() {
        return Map.of(ModelRole.EXTRACTION, raw("ai.llm.extraction-effort", null),
                ModelRole.SUMMARY, raw("ai.llm.summary-effort", null),
                ModelRole.SYNTHESIS, raw("ai.llm.synthesis-effort", null));
    }

    public boolean storeContent() {
        return getBool("ai.store-content", null);
    }

    public boolean workerEnabled() {
        return getBool("worker.enabled", null);
    }

    /** 全頁影像頁的文字層至少幾字才不 OCR。 */
    public int textLayerMinChars() {
        return getInt("parse.text-layer-min-chars", null);
    }

    /**
     * 領域的表格規則（專案覆寫 → 全域 → 內建預設）；領域為 null 或未登記時沒有規則。
     */
    public io.docrefinery.core.profile.TableRules tableRules(String domainId, UUID projectId) {
        if (domainId == null || registry.find(SettingsRegistry.tableRulesKey(domainId)).isEmpty()) {
            return io.docrefinery.core.profile.TableRules.NONE;
        }
        return io.docrefinery.api.table.TableRulesJson.parse(raw(SettingsRegistry.tableRulesKey(domainId), projectId));
    }

    /** 分欄判定：每欄內容至少佔頁高的比例（0..1）。 */
    public double columnMinHeight() {
        return getInt("layout.column-min-height", null) / 100.0;
    }

    /** 文字層頁是否還原逐列清單。 */
    public boolean restoreRows() {
        return getBool("layout.restore-rows", null);
    }

    public boolean ocrToTraditional() {
        return getBool("ocr.to-traditional", null);
    }

    public DataSize uploadLimit(String key) {
        return DataSize.parse(raw(key, null));
    }

    public Duration retryBackoff() {
        return DurationStyle.detectAndParse(raw("ai.retry-backoff", null));
    }

    private SettingsRegistry.Definition definition(String key) {
        return registry.find(key).orElseThrow(() -> new UnknownSettingException(key));
    }

    private static String actor(String actor) {
        return actor == null || actor.isBlank() ? "未具名" : actor.strip();
    }
}
