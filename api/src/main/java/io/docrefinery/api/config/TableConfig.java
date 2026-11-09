package io.docrefinery.api.config;

import io.docrefinery.api.project.ProfileCatalog;
import io.docrefinery.api.settings.RuntimeSettings;
import io.docrefinery.api.table.TableWorker;
import io.docrefinery.api.table.TableWorkerScheduler;
import io.docrefinery.core.profile.DomainProfile;
import io.docrefinery.llm.jev.JevClient;
import io.docrefinery.pipeline.table.TableClassifier;
import io.docrefinery.pipeline.table.TableExtractor;
import io.docrefinery.storage.document.ParsedDocumentRepository;
import io.docrefinery.storage.table.TableFactStore;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * M3 表格入庫的組裝：worker、排程、各領域的事實檢視。Jev 沒設定金鑰時只用規則分類（規則判斷不了的表格待審）。
 */
@Configuration
public class TableConfig {

    private static final Logger log = LoggerFactory.getLogger(TableConfig.class);

    @Bean
    TableWorker tableWorker(TableFactStore store, ParsedDocumentRepository parsed,
                            io.docrefinery.storage.schema.ProjectSchemaStore schema,
                            ObjectProvider<JevClient> jev, RuntimeSettings settings, DocrefineryProperties props,
                            Clock clock, ObjectProvider<io.docrefinery.llm.chat.LlmGateway> gateway,
                            ObjectProvider<io.docrefinery.core.storage.ObjectStore> objects,
                            io.docrefinery.storage.ai.AiResultCacheStore cache,
                            org.springframework.jdbc.core.simple.JdbcClient jdbc, AiProperties ai) {
        TableWorker worker = new TableWorker(store, parsed,
                new TableExtractor(new TableClassifier(jev.getIfAvailable())),
                settings, clock, props.worker().classifyLease(), schema);
        // 有 LLM 金鑰與物件儲存時才能做表格 LLM 重建（模式由設定 table.llm-extraction 決定）
        io.docrefinery.llm.chat.LlmGateway llm = gateway.getIfAvailable();
        io.docrefinery.core.storage.ObjectStore store2 = objects.getIfAvailable();
        if (llm != null && store2 != null) {
            worker.withLlm(new io.docrefinery.api.table.TableLlmSupport(jdbc, store2, llm, cache, settings, clock,
                    ai.llm().model()));
        }
        return worker;
    }

    /** 公式看圖轉 LaTeX（解析完成前）：沒有 LLM 金鑰時原樣回傳；ParseWorker 以 setter 注入。 */
    @Bean
    io.docrefinery.api.task.ParseWorker.FormulaStep formulaStep(
            ObjectProvider<io.docrefinery.llm.chat.LlmGateway> gateway,
            io.docrefinery.storage.ai.AiResultCacheStore cache, RuntimeSettings settings, Clock clock, AiProperties ai) {
        io.docrefinery.llm.chat.LlmGateway llm = gateway.getIfAvailable();
        if (llm == null) {
            return (doc, pdf, taskId) -> doc;
        }
        return new io.docrefinery.api.task.FormulaLlmSupport(llm, cache, settings, clock, ai.llm().model());
    }

    @Bean
    TableWorkerScheduler tableWorkerScheduler(TableWorker worker, RuntimeSettings settings,
                                              DocrefineryProperties props) {
        return new TableWorkerScheduler(worker, () -> props.worker().enabled() && settings.workerEnabled());
    }

    /** 對齊（M3 階段 B）：表格歸種類、標籤對齊維度、單位換算；Jev 沒設金鑰時只用關鍵字與同文件沿用。 */
    @Bean
    io.docrefinery.api.table.TableAlignWorker tableAlignWorker(TableFactStore store,
            io.docrefinery.storage.schema.ProjectSchemaStore schema, ObjectProvider<JevClient> jev,
            RuntimeSettings settings, DocrefineryProperties props, Clock clock,
            ObjectProvider<io.docrefinery.llm.chat.LlmGateway> gateway,
            io.docrefinery.storage.ai.AiResultCacheStore cacheStore, io.docrefinery.api.config.AiProperties ai) {
        io.docrefinery.api.table.TableAlignWorker worker = new io.docrefinery.api.table.TableAlignWorker(store, schema,
                new io.docrefinery.pipeline.table.align.TableCategorizer(jev.getIfAvailable()), settings, clock,
                props.worker().classifyLease());
        io.docrefinery.llm.chat.LlmGateway g = gateway.getIfAvailable();
        if (g == null) {
            return worker;
        }
        // 表格摘要的 highlights：LLM 只看程式算好的 JSON，Jev 檢查依據；設定 table.highlights 可關；結果快取
        io.docrefinery.pipeline.digest.CachedDigestCalls.Cache cache =
                io.docrefinery.pipeline.digest.CachedDigestCalls.of(cacheStore, clock);
        return worker.withHighlighter(() -> {
            if (!settings.getBool("table.highlights", null)) {
                return null;
            }
            boolean cached = settings.getBool("ai.result-cache", null);
            io.docrefinery.pipeline.digest.DocumentDigester.Summarize llm =
                    (role, purpose, prompt) -> g.text(role, purpose, prompt, null);
            if (cached) {
                llm = io.docrefinery.pipeline.digest.CachedDigestCalls.llm(llm, cache, ai.llm().model());
            }
            JevClient j = jev.getIfAvailable();
            io.docrefinery.pipeline.digest.DocumentDigester.Judge judge =
                    j == null ? null : new io.docrefinery.pipeline.digest.JevDigestJudge(j, null);
            if (judge != null && cached) {
                judge = io.docrefinery.pipeline.digest.CachedDigestCalls.judge(judge, cache, ai.jev().model(),
                        io.docrefinery.pipeline.digest.JevDigestJudge.QUESTIONS_VERSION);
            }
            return new io.docrefinery.pipeline.table.summary.TableHighlighter(llm, judge,
                    settings.getDouble("digest.support-threshold", null));
        });
    }

    @Bean
    io.docrefinery.api.table.TableAlignScheduler tableAlignScheduler(io.docrefinery.api.table.TableAlignWorker worker,
            RuntimeSettings settings, DocrefineryProperties props) {
        return new io.docrefinery.api.table.TableAlignScheduler(worker,
                () -> props.worker().enabled() && settings.workerEnabled());
    }

    /** 公開資料更新字典（行政區）；來源網址在設定頁。 */
    @Bean
    io.docrefinery.api.project.RegionDictionarySync regionDictionarySync(
            io.docrefinery.api.project.ProjectSchemaService schema, RuntimeSettings settings) {
        return new io.docrefinery.api.project.RegionDictionarySync(schema,
                () -> settings.raw("dictionary.region-source-url", null));
    }

    /** 表格資料查詢服務（REST 與 MCP 共用）；Jev 沒設金鑰時指標選擇只用字面相近度。 */
    @Bean
    io.docrefinery.pipeline.table.query.TableDataService tableDataService(
            io.docrefinery.storage.table.FactQueryStore query, io.docrefinery.storage.schema.ProjectSchemaStore schema,
            ObjectProvider<JevClient> jev) {
        return new io.docrefinery.pipeline.table.query.TableDataService(query, schema,
                new io.docrefinery.pipeline.table.query.IndicatorResolver(jev.getIfAvailable()));
    }

    /** 啟動時為每個領域建立 v_fact_&lt;領域&gt; 檢視。 */
    @Bean
    ApplicationRunner tableDomainViews(ProfileCatalog profiles, TableFactStore store) {
        return args -> {
            // 每個領域都建（規則隨時可在設定頁開啟，檢視不必等重啟）
            for (DomainProfile p : profiles.all()) {
                log.info("建立領域事實檢視 {}", store.createDomainView(p.id()));
            }
        };
    }
}
