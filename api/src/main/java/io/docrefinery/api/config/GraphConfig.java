package io.docrefinery.api.config;

import io.docrefinery.api.graph.GraphScheduler;
import io.docrefinery.api.graph.GraphService;
import io.docrefinery.api.settings.RuntimeSettings;
import io.docrefinery.pipeline.table.query.TableDataService;
import io.docrefinery.storage.chunk.ChunkDigestStore;
import io.docrefinery.storage.graph.GraphStore;
import io.docrefinery.storage.table.TableFactStore;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 輕量 GraphRAG（RAG 階段 5）：圖由既有資料以 SQL 建出（不呼叫 LLM），資料指紋變動時背景重建。
 */
@Configuration(proxyBeanMethods = false)
public class GraphConfig {

    @Bean
    GraphService graphService(GraphStore graph, ChunkDigestStore digests, TableFactStore tables,
                              ObjectProvider<TableDataService> tableData, JdbcClient jdbc, Clock clock) {
        return new GraphService(graph, digests, tables, tableData.getIfAvailable(), jdbc, clock);
    }

    @Bean
    GraphScheduler graphScheduler(GraphService graph, RuntimeSettings settings, DocrefineryProperties props) {
        return new GraphScheduler(graph, () -> props.worker().enabled() && settings.workerEnabled());
    }
}
