package io.docrefinery.api.project;

import io.docrefinery.core.profile.DomainProfile;
import io.docrefinery.core.profile.TopicDefinition;
import io.docrefinery.storage.domain.DomainProfileStore;
import io.docrefinery.storage.table.TableFactStore;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 領域設定頁：內建領域（profiles/*.yaml）唯讀；自訂領域存資料庫（domain_profile），可新增、修改、刪除。
 * 建立時把自訂來源掛到 {@link ProfileCatalog}，建專案、AI 建議議題等既有流程不必改就看得到自訂領域。
 */
public class DomainService {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ProfileCatalog catalog;
    private final DomainProfileStore store;
    /** 建立領域事實檢視 v_fact_<領域>（可為 null，單元測試不用） */
    private final TableFactStore facts;
    private final Clock clock;
    /** 新增或修改後通知（設定頁登記這個領域的表格規則） */
    private java.util.function.Consumer<DomainView> saved = v -> { };

    /** 設定頁顯示用：builtin＝內建不可改；baseDomain＝表格範本沿用的領域。 */
    public record DomainView(String id, String name, String description, List<TopicDefinition> seedTopics,
                             boolean builtin, String baseDomain) {
    }

    /** 新增／修改的輸入。 */
    public record DomainInput(String name, String description, List<TopicDefinition> seedTopics, String baseDomain) {
    }

    /** 還有專案在用，不能刪。 */
    public static class InUseException extends IllegalStateException {
        public InUseException(String message) {
            super(message);
        }
    }

    public DomainService(ProfileCatalog catalog, DomainProfileStore store, TableFactStore facts, Clock clock) {
        this.catalog = catalog;
        this.store = store;
        this.facts = facts;
        this.clock = clock;
        catalog.useCustom(() -> store.list().stream().map(DomainService::toCustom).toList());
    }

    /** 設定新增或修改後的通知。 */
    public void onSaved(java.util.function.Consumer<DomainView> listener) {
        this.saved = listener;
    }

    /** 全部領域：內建在前。 */
    public List<DomainView> list() {
        List<DomainView> out = new ArrayList<>();
        for (DomainProfile p : catalog.all()) {
            boolean builtin = catalog.isBuiltin(p.id());
            out.add(new DomainView(p.id(), p.name(), p.description(), p.seedTopics(), builtin,
                    builtin ? null : catalog.templateDomain(p.id())));
        }
        return out;
    }

    /** 新增自訂領域；代號自動產生（custom-xxxxxxxx），並建立領域事實檢視。 */
    public DomainView create(DomainInput in) {
        String id = "custom-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        save(id, in);
        if (facts != null) {
            facts.createDomainView(id);
        }
        DomainView v = view(id);
        saved.accept(v);
        return v;
    }

    /** 修改自訂領域（內建不能改）。 */
    public DomainView update(String id, DomainInput in) {
        if (catalog.isBuiltin(id)) {
            throw new ProjectService.InvalidInputException("內建領域不能修改，可以複製成新領域再改");
        }
        if (store.find(id).isEmpty()) {
            throw new NoSuchElementException("找不到領域：" + id);
        }
        save(id, in);
        DomainView v = view(id);
        saved.accept(v);
        return v;
    }

    /** 刪除自訂領域；有專案在用時不能刪。 */
    public void delete(String id) {
        if (catalog.isBuiltin(id)) {
            throw new ProjectService.InvalidInputException("內建領域不能刪除");
        }
        int n = store.projectsUsing(id);
        if (n > 0) {
            throw new InUseException("還有 " + n + " 個專案使用這個領域，不能刪除");
        }
        store.delete(id);
    }

    /** 驗證並存檔：名稱必填且不重複；表格範本只能沿用內建領域（範本檔只有內建領域有）。 */
    private void save(String id, DomainInput in) {
        String name = in.name() == null ? "" : in.name().strip();
        if (name.isEmpty() || name.length() > 128) {
            throw new ProjectService.InvalidInputException("領域名稱須為 1～128 字");
        }
        if (catalog.all().stream().anyMatch(p -> !p.id().equals(id) && p.name().equals(name))) {
            throw new ProjectService.DuplicateNameException("已有同名領域：" + name);
        }
        String base = in.baseDomain() == null || in.baseDomain().isBlank() ? null : in.baseDomain();
        if (base != null && !catalog.isBuiltin(base)) {
            throw new ProjectService.InvalidInputException("表格範本只能沿用內建領域：" + base);
        }
        List<TopicDefinition> topics = new ArrayList<>();
        for (TopicDefinition t : in.seedTopics() == null ? List.<TopicDefinition>of() : in.seedTopics()) {
            if (t != null && t.name() != null && !t.name().isBlank()) {
                topics.add(new TopicDefinition(t.name().strip(), blankToNull(t.description())));
            }
        }
        store.save(new DomainProfileStore.Row(id, name, blankToNull(in.description()), JSON.writeValueAsString(topics),
                base, clock.instant()));
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    private DomainView view(String id) {
        return list().stream().filter(v -> v.id().equals(id)).findFirst().orElseThrow();
    }

    private static ProfileCatalog.Custom toCustom(DomainProfileStore.Row r) {
        List<TopicDefinition> topics = new ArrayList<>();
        for (JsonNode t : JSON.readTree(r.seedTopicsJson() == null ? "[]" : r.seedTopicsJson())) {
            topics.add(new TopicDefinition(t.path("name").asString(), t.path("description").asString(null)));
        }
        return new ProfileCatalog.Custom(new DomainProfile(r.id(), r.name(), r.description(), topics), r.baseDomain());
    }
}
