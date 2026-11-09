package io.docrefinery.api.agent;

import io.docrefinery.storage.report.ReportTemplateStore;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 啟動時把內建報告樣板（prompts/report-templates.json）寫進 report_template（全域、builtin）；
 * 已存在的內建樣板會更新成檔案裡的版本，使用者自訂的（builtin=false）不動。
 */
@Component
public class ReportTemplateSeeder {

    private static final Logger log = LoggerFactory.getLogger(ReportTemplateSeeder.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ReportTemplateStore store;
    private final Clock clock;

    public ReportTemplateSeeder(ReportTemplateStore store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void seed() {
        try (InputStream in = ReportTemplateSeeder.class.getResourceAsStream("/prompts/report-templates.json")) {
            int n = 0;
            for (JsonNode t : JSON.readTree(in)) {
                store.upsertBuiltin(t.path("key").asString(), t.path("name").asString(), t.path("description").asString(""),
                        JSON.writeValueAsString(t.path("match")), JSON.writeValueAsString(t.path("spec")), clock.instant());
                n++;
            }
            log.info("內建報告樣板 {} 個已寫入", n);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (RuntimeException e) {
            // 樣板寫入失敗不影響啟動（報告仍可用檔案裡的內建樣板）
            log.warn("內建報告樣板寫入失敗：{}", e.toString());
        }
    }
}
