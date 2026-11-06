package io.docrefinery.adapters;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 測試資源讀取工具：從 classpath 載入 fixture。
 */
public final class TestResources {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private TestResources() {
    }

    /** 讀取 classpath 上的文字檔（UTF-8）。 */
    public static String text(String path) {
        try (InputStream in = TestResources.class.getClassLoader().getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalArgumentException("找不到測試資源：" + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 讀取 classpath 上的 JSON 檔。 */
    public static JsonNode json(String path) {
        return MAPPER.readTree(text(path));
    }

    /** 把 JSON 字串解析成節點，給測試內嵌的小型 JSON 用。 */
    public static JsonNode jsonOf(String json) {
        return MAPPER.readTree(json);
    }
}
