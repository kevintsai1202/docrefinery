package io.docrefinery.api.project;

import io.docrefinery.core.profile.DomainProfile;
import io.docrefinery.core.profile.TopicDefinition;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * 領域設定目錄：啟動時讀取 profiles/*.yaml（*.yml）。設定檔有誤直接失敗並指出檔名，不帶病啟動。
 */
public final class ProfileCatalog {

    /** id → 設定，依 id 排序。 */
    private final Map<String, DomainProfile> profiles;

    private ProfileCatalog(Map<String, DomainProfile> profiles) {
        this.profiles = profiles;
    }

    /**
     * 讀取目錄下所有 YAML 設定檔。
     *
     * @throws IllegalStateException 目錄不存在、檔案格式錯誤、缺少 id／name、id 重複
     */
    public static ProfileCatalog load(Path dir) {
        if (!Files.isDirectory(dir)) {
            throw new IllegalStateException("找不到領域設定目錄：" + dir.toAbsolutePath());
        }
        List<DomainProfile> loaded = new ArrayList<>();
        try (Stream<Path> files = Files.list(dir)) {
            for (Path f : files.filter(ProfileCatalog::isYaml).sorted().toList()) {
                loaded.add(read(f));
            }
        } catch (IOException e) {
            throw new IllegalStateException("讀取領域設定目錄失敗：" + dir, e);
        }
        Map<String, DomainProfile> byId = new LinkedHashMap<>();
        loaded.stream().sorted(Comparator.comparing(DomainProfile::id)).forEach(p -> {
            if (byId.putIfAbsent(p.id(), p) != null) {
                throw new IllegalStateException("領域代號重複：" + p.id());
            }
        });
        return new ProfileCatalog(byId);
    }

    /** 全部領域，依 id 排序。 */
    public List<DomainProfile> all() {
        return List.copyOf(profiles.values());
    }

    public Optional<DomainProfile> find(String id) {
        return Optional.ofNullable(id == null ? null : profiles.get(id));
    }

    private static boolean isYaml(Path f) {
        String n = f.getFileName().toString();
        return n.endsWith(".yaml") || n.endsWith(".yml");
    }

    /** 讀單一檔案；SafeConstructor 只產生基本型別，不會依 YAML 標籤建立任意物件。 */
    @SuppressWarnings("unchecked")
    private static DomainProfile read(Path f) {
        String file = f.getFileName().toString();
        Map<String, Object> m;
        try (Reader r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
            Object doc = new Yaml(new SafeConstructor(new LoaderOptions())).load(r);
            if (!(doc instanceof Map)) {
                throw new IllegalStateException("領域設定 " + file + " 不是 YAML 物件");
            }
            m = (Map<String, Object>) doc;
        } catch (IOException | RuntimeException e) {
            if (e instanceof IllegalStateException ise) {
                throw ise;
            }
            throw new IllegalStateException("領域設定 " + file + " 格式錯誤：" + e.getMessage(), e);
        }
        String id = text(m.get("id"));
        String name = text(m.get("name"));
        if (id == null || name == null) {
            throw new IllegalStateException("領域設定 " + file + " 缺少必要欄位 id 或 name");
        }
        List<TopicDefinition> seeds = new ArrayList<>();
        if (m.get("seedTopics") instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Map<?, ?> t && text(t.get("name")) != null) {
                    seeds.add(new TopicDefinition(text(t.get("name")), text(t.get("description"))));
                } else {
                    throw new IllegalStateException("領域設定 " + file + " 的 seedTopics 每項須有 name");
                }
            }
        }
        return new DomainProfile(id, name, text(m.get("description")), seeds);
    }

    private static String text(Object o) {
        if (o == null) {
            return null;
        }
        String s = o.toString().strip();
        return s.isEmpty() ? null : s;
    }
}
