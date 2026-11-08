package io.docrefinery.api.project;

import io.docrefinery.api.project.ProjectService.InvalidInputException;
import io.docrefinery.storage.schema.CategoryRow;
import io.docrefinery.storage.schema.DimensionRow;
import io.docrefinery.storage.schema.DimensionValueRow;
import io.docrefinery.storage.schema.ProjectSchemaStore;
import io.docrefinery.storage.schema.SchemaAudit;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 專案的表格種類與維度（M3 階段 A）：建專案時從領域範本複製，之後在專案頁調整，每次修改都留紀錄。
 * 範本在 classpath:domain-templates/&lt;領域&gt;.json，只在套用時讀取；專案的定義存資料庫。
 */
@Service
public class ProjectSchemaService {

    /** 代碼：小寫英數、連字號、底線。 */
    private static final Pattern CODE = Pattern.compile("[a-z0-9][a-z0-9_-]{0,63}");
    private static final Set<String> SOURCES = Set.of("TEMPLATE", "USER", "AI");
    private static final Set<String> VALUE_SOURCES = Set.of("BUILTIN", "USER", "JEV", "OPEN_DATA");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ProjectSchemaStore store;
    private final ProjectService projects;
    private final Clock clock;
    /** 表格事實：定義或字典修改後重設對齊（背景重跑），以及待確認標籤。 */
    private final io.docrefinery.storage.table.TableFactStore tables;

    /** 重新對齊時建立批次任務（可看進度）。 */
    private final io.docrefinery.api.batch.BatchService batches;

    public ProjectSchemaService(ProjectSchemaStore store, ProjectService projects, Clock clock,
                                io.docrefinery.storage.table.TableFactStore tables,
                                io.docrefinery.api.batch.BatchService batches) {
        this.batches = batches;
        this.store = store;
        this.projects = projects;
        this.clock = clock;
        this.tables = tables;
    }

    /**
     * 專案的定義（API 與之後的 MCP「列出可查的種類與維度」共用）。
     *
     * @param categories 表格種類
     * @param dimensions 維度與標準值（期間不在其中：事實上已正規化為西元年或年月）
     */
    public record SchemaView(List<CategoryRow> categories, List<DimensionRow> dimensions) {
    }

    /** 範本內容。 */
    public record Template(List<CategoryRow> categories, List<DimensionRow> dimensions) {
    }

    @Transactional(readOnly = true)
    public Optional<SchemaView> get(UUID projectId) {
        if (!projects.exists(projectId)) {
            return Optional.empty();
        }
        return Optional.of(new SchemaView(store.categories(projectId), store.dimensions(projectId)));
    }

    /**
     * 套用領域範本：依代碼 upsert（保留專案自訂、範本沒有的項目），每項留紀錄。
     *
     * @return 套用後的定義；專案不存在或沒有領域時 empty
     */
    @Transactional
    public Optional<SchemaView> applyTemplate(UUID projectId, String actor) {
        Optional<String> domain = projects.find(projectId).map(p -> p.getDomain());
        if (domain.isEmpty() || domain.get() == null) {
            return Optional.empty();
        }
        Template t = template(domain.get());
        List<CategoryRow> categories = mergeByCode(store.categories(projectId), t.categories(), CategoryRow::code);
        List<DimensionRow> dimensions = mergeByCode(store.dimensions(projectId), t.dimensions(), DimensionRow::code);
        boolean changed = store.replaceCategories(projectId, categories, actor(actor), clock.instant());
        changed |= store.replaceDimensions(projectId, dimensions, actor(actor), clock.instant());
        if (changed) {
            realign(projectId, actor, "套用領域範本後重新對齊");
        }
        return get(projectId);
    }

    /** 新專案：沒有任何定義時套用範本（建專案流程呼叫）。 */
    @Transactional
    public void initialize(UUID projectId, String domain) {
        if (domain != null && store.isEmpty(projectId)) {
            Template t = template(domain);
            store.replaceCategories(projectId, t.categories(), "系統（建專案）", clock.instant());
            store.replaceDimensions(projectId, t.dimensions(), "系統（建專案）", clock.instant());
        }
    }

    /**
     * 整批取代表格種類。
     *
     * @throws InvalidInputException 代碼或名稱不合法、重複、來源不合法
     */
    @Transactional
    public Optional<SchemaView> replaceCategories(UUID projectId, List<CategoryRow> input, String actor) {
        if (!projects.exists(projectId)) {
            return Optional.empty();
        }
        List<CategoryRow> rows = validateCategories(input == null ? List.of() : input);
        if (store.replaceCategories(projectId, rows, actor(actor), clock.instant())) {
            // 種類改變：已入庫文件的對齊重設，背景重新歸類（不重新抽表格）
            realign(projectId, actor, "修改表格種類後重新對齊");
        }
        return get(projectId);
    }

    /**
     * 整批取代維度（含標準值）。
     *
     * @throws InvalidInputException 代碼、名稱、標準值不合法或重複、同義詞撞到其他值、改制目標不存在、日期錯誤
     */
    @Transactional
    public Optional<SchemaView> replaceDimensions(UUID projectId, List<DimensionRow> input, String actor) {
        return replaceDimensions(projectId, input, actor, null);
    }

    /**
     * 整批取代維度；給了 scopeLabels 時只重新對齊表格標籤含這些文字的文件（例如公開資料只新增地名）。
     *
     * @param scopeLabels 新增的標籤文字；null 表示全部文件重新對齊（值可能被刪改時用）
     */
    @Transactional
    public Optional<SchemaView> replaceDimensions(UUID projectId, List<DimensionRow> input, String actor,
            java.util.Collection<String> scopeLabels) {
        if (!projects.exists(projectId)) {
            return Optional.empty();
        }
        List<DimensionRow> rows = validateDimensions(input == null ? List.of() : input);
        if (store.replaceDimensions(projectId, rows, actor(actor), clock.instant())) {
            // 維度或字典改變：已入庫文件重新對齊
            if (scopeLabels == null) {
                realign(projectId, actor, "修改維度與字典後重新對齊");
            } else if (!scopeLabels.isEmpty()) {
                batches.recordRealign(projectId, tables.resetAlign(projectId, scopeLabels),
                        "字典新增值後重新對齊（僅含新值的文件）", actor(actor));
            }
        }
        return get(projectId);
    }

    /** 待確認的標籤（對不到維度值），依次數多到少。 */
    @Transactional(readOnly = true)
    public List<io.docrefinery.storage.table.CandidateRow> candidates(UUID projectId, String status) {
        return tables.candidates(projectId, status == null ? "PENDING" : status, 500);
    }

    /**
     * 接受一個待確認標籤：加為維度標準值的同義詞（標準值不存在就新增），寫修改紀錄，標記已處理並重新對齊。
     *
     * @throws InvalidInputException 維度不存在、標準值空白
     */
    @Transactional
    public Optional<SchemaView> acceptCandidate(UUID projectId, String label, String dimensionCode, String value,
                                                String actor) {
        if (!projects.exists(projectId)) {
            return Optional.empty();
        }
        String v = value == null ? "" : value.strip();
        if (v.isEmpty() || label == null || label.isBlank()) {
            throw new InvalidInputException("須指定標籤與標準值");
        }
        List<DimensionRow> dims = new ArrayList<>(store.dimensions(projectId));
        int idx = -1;
        for (int i = 0; i < dims.size(); i++) {
            if (dims.get(i).code().equals(dimensionCode)) {
                idx = i;
            }
        }
        if (idx < 0) {
            throw new InvalidInputException("找不到維度：" + dimensionCode);
        }
        DimensionRow d = dims.get(idx);
        List<DimensionValueRow> values = new ArrayList<>(d.values());
        boolean found = false;
        for (int i = 0; i < values.size(); i++) {
            DimensionValueRow x = values.get(i);
            if (x.value().equals(v)) {
                found = true;
                if (!x.value().equals(label) && !x.synonyms().contains(label)) {
                    List<String> syn = new ArrayList<>(x.synonyms());
                    syn.add(label);
                    values.set(i, new DimensionValueRow(x.value(), syn, x.parentValue(), x.validFrom(), x.validTo(),
                            x.replacedBy(), x.source()));
                }
            }
        }
        if (!found) {
            values.add(new DimensionValueRow(v, v.equals(label) ? List.of() : List.of(label), null, null, null, null,
                    "USER"));
        }
        dims.set(idx, new DimensionRow(d.code(), d.name(), d.description(), d.required(), d.source(), values));
        replaceDimensions(projectId, dims, actor);
        tables.resolveCandidate(projectId, label, "ACCEPTED", dimensionCode, v, clock.instant());
        return get(projectId);
    }

    /** 忽略一個待確認標籤（不是維度值，例如指標名稱）。 */
    @Transactional
    public boolean ignoreCandidate(UUID projectId, String label) {
        return tables.resolveCandidate(projectId, label, "IGNORED", null, null, clock.instant());
    }

    @Transactional(readOnly = true)
    public List<SchemaAudit> history(UUID projectId) {
        return store.history(projectId, 200);
    }

    /** 讀取並驗證領域範本；沒有範本的領域回傳空範本。 */
    public static Template template(String domain) {
        try (InputStream in = ProjectSchemaService.class.getResourceAsStream("/domain-templates/" + domain + ".json")) {
            if (in == null) {
                return new Template(List.of(), List.of());
            }
            JsonNode root = JSON.readTree(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            List<CategoryRow> categories = new ArrayList<>();
            for (JsonNode c : root.path("categories")) {
                categories.add(new CategoryRow(text(c, "code"), text(c, "name"), text(c, "description"),
                        strings(c.path("keywords")), strings(c.path("expectedDimensions")), "TEMPLATE"));
            }
            List<DimensionRow> dimensions = new ArrayList<>();
            for (JsonNode d : root.path("dimensions")) {
                List<DimensionValueRow> values = new ArrayList<>();
                for (JsonNode v : d.path("values")) {
                    values.add(new DimensionValueRow(text(v, "value"), strings(v.path("synonyms")),
                            text(v, "parentValue"), date(text(v, "validFrom")), date(text(v, "validTo")),
                            text(v, "replacedBy"), "BUILTIN"));
                }
                dimensions.add(new DimensionRow(text(d, "code"), text(d, "name"), text(d, "description"),
                        d.path("required").asBoolean(false), "TEMPLATE", values));
            }
            return new Template(validateCategories(categories), validateDimensions(dimensions));
        } catch (IOException e) {
            throw new IllegalStateException("讀取領域範本失敗：" + domain, e);
        }
    }

    static List<CategoryRow> validateCategories(List<CategoryRow> input) {
        Set<String> codes = new HashSet<>();
        Set<String> names = new HashSet<>();
        List<CategoryRow> out = new ArrayList<>();
        for (CategoryRow c : input) {
            String code = code(c.code(), "表格種類");
            String name = name(c.name(), "表格種類");
            if (!codes.add(code) || !names.add(name)) {
                throw new InvalidInputException("表格種類重複：" + name);
            }
            String source = c.source() == null ? "USER" : c.source();
            if (!SOURCES.contains(source)) {
                throw new InvalidInputException("表格種類來源須為 TEMPLATE、USER 或 AI：" + name);
            }
            out.add(new CategoryRow(code, name, blankToNull(c.description()), clean(c.keywords()),
                    clean(c.expectedDimensions()), source));
        }
        return out;
    }

    static List<DimensionRow> validateDimensions(List<DimensionRow> input) {
        Set<String> codes = new HashSet<>();
        Set<String> names = new HashSet<>();
        List<DimensionRow> out = new ArrayList<>();
        for (DimensionRow d : input) {
            String code = code(d.code(), "維度");
            String name = name(d.name(), "維度");
            if (!codes.add(code) || !names.add(name)) {
                throw new InvalidInputException("維度重複：" + name);
            }
            String source = d.source() == null ? "USER" : d.source();
            if (!SOURCES.contains(source)) {
                throw new InvalidInputException("維度來源須為 TEMPLATE、USER 或 AI：" + name);
            }
            out.add(new DimensionRow(code, name, blankToNull(d.description()), d.required(), source,
                    validateValues(name, d.values())));
        }
        return out;
    }

    /** 標準值：不可空白或重複；同義詞不可撞到其他值；改制目標須存在；生效日不晚於失效日。 */
    private static List<DimensionValueRow> validateValues(String dimension, List<DimensionValueRow> input) {
        Map<String, String> owner = new HashMap<>();
        List<DimensionValueRow> out = new ArrayList<>();
        for (DimensionValueRow v : input) {
            String value = v.value() == null ? "" : v.value().strip();
            if (value.isEmpty() || value.length() > 200) {
                throw new InvalidInputException(dimension + " 的標準值須為 1～200 字");
            }
            if (owner.putIfAbsent(value, value) != null) {
                throw new InvalidInputException(dimension + " 的標準值或同義詞重複：" + value);
            }
            List<String> synonyms = clean(v.synonyms());
            for (String s : synonyms) {
                String prev = owner.putIfAbsent(s, value);
                if (prev != null && !prev.equals(value)) {
                    throw new InvalidInputException(dimension + " 的同義詞「" + s + "」同時屬於「" + prev + "」與「" + value + "」");
                }
            }
            if (v.validFrom() != null && v.validTo() != null && v.validFrom().isAfter(v.validTo())) {
                throw new InvalidInputException(dimension + " 的「" + value + "」生效日晚於失效日");
            }
            String source = v.source() == null ? "USER" : v.source();
            if (!VALUE_SOURCES.contains(source)) {
                throw new InvalidInputException(dimension + " 的「" + value + "」來源不合法：" + source);
            }
            out.add(new DimensionValueRow(value, synonyms, blankToNull(v.parentValue()), v.validFrom(), v.validTo(),
                    blankToNull(v.replacedBy()), source));
        }
        Set<String> values = new HashSet<>();
        out.forEach(v -> values.add(v.value()));
        for (DimensionValueRow v : out) {
            if (v.replacedBy() != null && !values.contains(v.replacedBy())) {
                throw new InvalidInputException(dimension + " 的「" + v.value() + "」改制後的值「" + v.replacedBy() + "」不在標準值中");
            }
        }
        return out;
    }

    /** 以代碼合併：既有項目保留（含使用者修改），範本有、既有沒有的補上。 */
    private static <T> List<T> mergeByCode(List<T> existing, List<T> template, java.util.function.Function<T, String> code) {
        List<T> out = new ArrayList<>(existing);
        Set<String> have = new HashSet<>();
        existing.forEach(e -> have.add(code.apply(e)));
        template.stream().filter(t -> !have.contains(code.apply(t))).forEach(out::add);
        return out;
    }

    private static String code(String code, String what) {
        String c = code == null ? "" : code.strip();
        if (!CODE.matcher(c).matches()) {
            throw new InvalidInputException(what + "代碼須為小寫英數、連字號或底線（1～64 字）：" + code);
        }
        return c;
    }

    private static String name(String name, String what) {
        String n = name == null ? "" : name.strip();
        if (n.isEmpty() || n.length() > 100) {
            throw new InvalidInputException(what + "名稱須為 1～100 字");
        }
        return n;
    }

    private static List<String> clean(List<String> list) {
        return list.stream().filter(s -> s != null && !s.isBlank()).map(String::strip).distinct().toList();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    private static String actor(String actor) {
        return actor == null || actor.isBlank() ? "未具名" : actor.strip();
    }

    private static String text(JsonNode node, String field) {
        String s = node.path(field).asString("").strip();
        return s.isEmpty() ? null : s;
    }

    private static List<String> strings(JsonNode node) {
        List<String> out = new ArrayList<>();
        node.forEach(n -> out.add(n.asString("")));
        return out;
    }

    private static LocalDate date(String s) {
        if (s == null) {
            return null;
        }
        try {
            return LocalDate.parse(s);
        } catch (DateTimeParseException e) {
            throw new IllegalStateException("範本日期格式錯誤：" + s, e);
        }
    }

    /** 重設對齊並建立重新對齊的批次任務。 */
    private void realign(UUID projectId, String actor, String label) {
        batches.recordRealign(projectId, tables.resetAlign(projectId), label, actor(actor));
    }
}
