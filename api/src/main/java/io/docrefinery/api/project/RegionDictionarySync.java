package io.docrefinery.api.project;

import io.docrefinery.api.project.ProjectSchemaService.SchemaView;
import io.docrefinery.storage.schema.DimensionRow;
import io.docrefinery.storage.schema.DimensionValueRow;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * 公開資料更新字典（P2-3）：從內政部國土測繪中心的行政區代碼 API 取得縣市與鄉鎮市區，
 * 與專案字典比對後先列差異（預覽），確認後才寫入（來源 OPEN_DATA、留修改紀錄、自動重新對齊）。
 *
 * <ul>
 *   <li>縣市（region）：補上字典沒有的縣市；字典有、公開資料沒有的（改制前的縣市）只列出，不刪除。</li>
 *   <li>行政區（district）：標準值為「縣市＋區名」（臺中市大里區），上層值為縣市；全國唯一的區名（大里區）加為同義詞，
 *       重名的（中區、東區）不加，避免誤配。對齊時行政區會帶出所屬縣市。</li>
 * </ul>
 */
public class RegionDictionarySync {

    /** 行政區維度代碼。 */
    public static final String DISTRICT = "district";
    private static final String REGION = "region";

    /**
     * 差異。
     *
     * @param addedRegions     字典沒有、要新增的縣市
     * @param missingRegions   字典有、公開資料沒有的縣市（多為改制前縣市，不刪除）
     * @param addedDistricts   要新增的行政區數
     * @param districtSamples  新增行政區樣本（最多 20 個）
     * @param ambiguousNames   重名、不加同義詞的區名
     * @param totalDistricts   公開資料的行政區總數
     */
    public record Diff(List<String> addedRegions, List<String> missingRegions, int addedDistricts,
                       List<String> districtSamples, List<String> ambiguousNames, int totalDistricts) {
    }

    /** 公開資料：縣市 → 區名清單。 */
    record Source(Map<String, List<String>> towns) {
    }

    private final ProjectSchemaService schema;
    /** API 位址（設定頁，預設內政部國土測繪中心）。 */
    private final Supplier<String> baseUrl;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public RegionDictionarySync(ProjectSchemaService schema, Supplier<String> baseUrl) {
        this.schema = schema;
        this.baseUrl = baseUrl;
    }

    /** 預覽差異（不寫入）。 */
    public Optional<Diff> preview(UUID projectId) {
        return schema.get(projectId).map(s -> diff(s, fetch()));
    }

    /** 套用：寫入字典（留修改紀錄、重新對齊），回傳套用的差異。 */
    public Optional<Diff> apply(UUID projectId, String actor) {
        Optional<SchemaView> current = schema.get(projectId);
        if (current.isEmpty()) {
            return Optional.empty();
        }
        Source src = fetch();
        Diff d = diff(current.get(), src);
        List<DimensionRow> merged = merged(current.get(), src);
        // 只重新對齊用到新增地名的文件（新增的值不會改變其他文件的對齊結果）
        schema.replaceDimensions(projectId, merged, actor == null ? "公開資料同步" : actor,
                addedLabels(current.get(), merged));
        return Optional.of(d);
    }

    /** 比對差異。 */
    static Diff diff(SchemaView s, Source src) {
        Set<String> regions = new LinkedHashSet<>();
        Set<String> districts = new LinkedHashSet<>();
        for (DimensionRow d : s.dimensions()) {
            if (d.code().equals(REGION)) {
                d.values().forEach(v -> regions.add(v.value()));
            }
            if (d.code().equals(DISTRICT)) {
                d.values().forEach(v -> districts.add(v.value()));
            }
        }
        List<String> added = src.towns().keySet().stream().filter(c -> !regions.contains(c)).toList();
        List<String> missing = regions.stream().filter(r -> !src.towns().containsKey(r)).toList();
        List<String> newDistricts = new ArrayList<>();
        src.towns().forEach((county, towns) -> towns.forEach(t -> {
            if (!districts.contains(county + t)) {
                newDistricts.add(county + t);
            }
        }));
        int total = src.towns().values().stream().mapToInt(List::size).sum();
        return new Diff(added, missing, newDistricts.size(), newDistricts.stream().limit(20).toList(),
                ambiguous(src), total);
    }

    /** 合併後的維度清單：縣市補上缺的、行政區維度整份以公開資料為準（保留使用者手動加的值）。 */
    static List<DimensionRow> merged(SchemaView s, Source src) {
        Set<String> dup = new java.util.HashSet<>(ambiguous(src));
        List<DimensionRow> out = new ArrayList<>();
        boolean hasDistrict = false;
        for (DimensionRow d : s.dimensions()) {
            if (d.code().equals(REGION)) {
                List<DimensionValueRow> values = new ArrayList<>(d.values());
                Set<String> have = new java.util.HashSet<>();
                values.forEach(v -> have.add(v.value()));
                src.towns().keySet().stream().filter(c -> !have.contains(c))
                        .forEach(c -> values.add(new DimensionValueRow(c, List.of(), null, null, null, null, "OPEN_DATA")));
                out.add(new DimensionRow(d.code(), d.name(), d.description(), d.required(), d.source(), values));
            } else if (d.code().equals(DISTRICT)) {
                hasDistrict = true;
                List<DimensionValueRow> values = new ArrayList<>(d.values().stream()
                        .filter(v -> !"OPEN_DATA".equals(v.source())).toList());
                values.addAll(districts(src, dup, values));
                out.add(new DimensionRow(d.code(), d.name(), d.description(), d.required(), d.source(), values));
            } else {
                out.add(d);
            }
        }
        if (!hasDistrict) {
            out.add(new DimensionRow(DISTRICT, "行政區", "鄉鎮市區（內政部行政區代碼）；對齊時帶出所屬縣市", false, "TEMPLATE",
                    districts(src, dup, List.of())));
        }
        return out;
    }

    /**
     * 合併後新增的縣市與行政區值、同義詞（重新對齊的範圍）。
     *
     * @param before 同步前的定義
     * @param merged 合併後的維度
     * @return 新出現的標籤文字
     */
    static List<String> addedLabels(SchemaView before, List<DimensionRow> merged) {
        Set<String> have = new java.util.HashSet<>();
        for (DimensionRow d : before.dimensions()) {
            if (d.code().equals(REGION) || d.code().equals(DISTRICT)) {
                d.values().forEach(v -> {
                    have.add(v.value());
                    have.addAll(v.synonyms());
                });
            }
        }
        Set<String> out = new LinkedHashSet<>();
        for (DimensionRow d : merged) {
            if (d.code().equals(REGION) || d.code().equals(DISTRICT)) {
                d.values().forEach(v -> {
                    if (!have.contains(v.value())) {
                        out.add(v.value());
                    }
                    v.synonyms().stream().filter(x -> !have.contains(x)).forEach(out::add);
                });
            }
        }
        return List.copyOf(out);
    }

    /** 公開資料的行政區值（略過使用者已手動建立的同名值）。 */
    private static List<DimensionValueRow> districts(Source src, Set<String> dup, List<DimensionValueRow> existing) {
        Set<String> have = new java.util.HashSet<>();
        existing.forEach(v -> {
            have.add(v.value());
            have.addAll(v.synonyms());
        });
        List<DimensionValueRow> out = new ArrayList<>();
        src.towns().forEach((county, towns) -> {
            for (String t : towns) {
                String value = county + t;
                if (have.contains(value)) {
                    continue;
                }
                // 全國唯一的區名才當同義詞（「大里區」），重名的（「中區」）不加
                List<String> synonyms = dup.contains(t) || have.contains(t) ? List.of() : List.of(t);
                out.add(new DimensionValueRow(value, synonyms, county, null, null, null, "OPEN_DATA"));
            }
        });
        return out;
    }

    /** 重名的區名（出現在兩個以上縣市）。 */
    static List<String> ambiguous(Source src) {
        Map<String, Integer> count = new HashMap<>();
        src.towns().values().forEach(ts -> ts.forEach(t -> count.merge(t, 1, Integer::sum)));
        return count.entrySet().stream().filter(e -> e.getValue() > 1).map(Map.Entry::getKey).sorted().toList();
    }

    /** 取公開資料：縣市清單，再逐一取各縣市的鄉鎮市區。 */
    Source fetch() {
        String base = baseUrl.get().replaceAll("/+$", "");
        Map<String, List<String>> towns = new LinkedHashMap<>();
        NodeList counties = xml(base + "/ListCounty").getElementsByTagName("countyItem");
        for (int i = 0; i < counties.getLength(); i++) {
            Element c = (Element) counties.item(i);
            String code = text(c, "countycode");
            String name = text(c, "countyname");
            List<String> list = new ArrayList<>();
            NodeList ts = xml(base + "/ListTown1/" + code).getElementsByTagName("townItem");
            for (int j = 0; j < ts.getLength(); j++) {
                list.add(text((Element) ts.item(j), "townname"));
            }
            towns.put(name, list);
        }
        if (towns.isEmpty()) {
            throw new IllegalStateException("公開資料沒有回傳縣市");
        }
        return new Source(towns);
    }

    private org.w3c.dom.Document xml(String url) {
        try {
            HttpResponse<byte[]> r = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30))
                    .GET().build(), HttpResponse.BodyHandlers.ofByteArray());
            if (r.statusCode() != 200) {
                throw new IllegalStateException("公開資料回應 HTTP " + r.statusCode() + "：" + url);
            }
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            // 防 XXE：不處理外部實體
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setXIncludeAware(false);
            f.setExpandEntityReferences(false);
            return f.newDocumentBuilder().parse(new ByteArrayInputStream(r.body()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("取公開資料被中斷：" + url, e);
        } catch (Exception e) {
            if (e instanceof IllegalStateException ise) {
                throw ise;
            }
            throw new IllegalStateException("取公開資料失敗：" + url + "（" + e.getMessage() + "）", e);
        }
    }

    private static String text(Element e, String tag) {
        NodeList n = e.getElementsByTagName(tag);
        return n.getLength() == 0 ? "" : new String(n.item(0).getTextContent().strip().getBytes(StandardCharsets.UTF_8),
                StandardCharsets.UTF_8);
    }
}
