package io.docrefinery.api.table;

import io.docrefinery.api.settings.RuntimeSettings;
import io.docrefinery.core.doc.BBox;
import io.docrefinery.core.doc.UnifiedDoc;
import io.docrefinery.core.doc.UnifiedDocJson;
import io.docrefinery.core.profile.TableRules;
import io.docrefinery.pipeline.table.NormalizedFact;
import io.docrefinery.pipeline.table.TableExtractor;
import io.docrefinery.storage.document.ParsedDocumentRepository;
import io.docrefinery.storage.table.FactRow;
import io.docrefinery.storage.table.TableClaim;
import io.docrefinery.storage.table.TableFactStore;
import io.docrefinery.storage.table.TableRow;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 背景表格入庫（M3）：解析完成的文件，依專案領域的表格規則（設定頁「表格規則」）抽出統計表、正規化成一格一筆的事實、驗證後寫入
 * doc_table／table_fact。領域沒有表格規則的標記 SKIPPED。
 * 流程：交易內領取（租約）→ 交易外抽取與分類（可能呼叫 Jev）→ 交易內整批取代。
 */
public class TableWorker {

    private static final Logger log = LoggerFactory.getLogger(TableWorker.class);
    private static final int MAX_ERROR_CHARS = 2000;

    private final TableFactStore store;
    private final ParsedDocumentRepository parsed;
    private final TableExtractor extractor;
    private final RuntimeSettings settings;
    private final Clock clock;
    /** 單份文件入庫的租約。 */
    private final Duration lease;

    /** 表格 LLM 重建；null 時只用 docling（沒有 LLM 金鑰或測試）。 */
    private TableLlmSupport llm;

    /** 啟用表格 LLM 重建（設定 table.llm-extraction 決定模式）。 */
    public TableWorker withLlm(TableLlmSupport llm) {
        this.llm = llm;
        return this;
    }

    /** 專案維度（縣市字典供文件地區比對）；null 時不比對地區。 */
    private final io.docrefinery.storage.schema.ProjectSchemaStore schema;

    public TableWorker(TableFactStore store, ParsedDocumentRepository parsed,
                       TableExtractor extractor, RuntimeSettings settings, Clock clock, Duration lease) {
        this(store, parsed, extractor, settings, clock, lease, null);
    }

    public TableWorker(TableFactStore store, ParsedDocumentRepository parsed, TableExtractor extractor,
                       RuntimeSettings settings, Clock clock, Duration lease,
                       io.docrefinery.storage.schema.ProjectSchemaStore schema) {
        this.schema = schema;
        this.store = store;
        this.parsed = parsed;
        this.extractor = extractor;
        this.settings = settings;
        this.clock = clock;
        this.lease = lease;
    }

    /**
     * 處理一份待入庫文件。
     *
     * @return 有領到文件（不論成敗）為 true
     */
    public boolean runOnce() {
        Optional<TableClaim> claimed = store.claimPending(clock.instant(), lease);
        if (claimed.isEmpty()) {
            return false;
        }
        TableClaim c = claimed.get();
        try {
            TableRules rules = settings.tableRules(c.domain(), c.projectId());
            if (!rules.enabled()) {
                store.markSkipped(c.documentId(), c.parsedId());
                return true;
            }
            UnifiedDoc doc = UnifiedDocJson.read(parsed.findById(c.parsedId())
                    .orElseThrow(() -> new IllegalStateException("找不到解析結果 " + c.parsedId())).getContent());
            List<TableExtractor.ExtractedTable> tables;
            // 表格 LLM 重建（設定 table.llm-extraction）：一份文件開一次 PDF，各表共用
            Optional<TableLlmSupport.Session> session = llm == null ? Optional.empty()
                    : llm.open(c.documentId(), c.projectId());
            try {
                tables = extractor.extract(doc, rules,
                        settings.getDouble("table.rule-min-ratio", c.projectId()),
                        settings.getDouble("table.review-threshold", c.projectId()),
                        io.docrefinery.llm.audit.CorrelationIds.document(c.documentId()),
                        session.<java.util.function.Function<io.docrefinery.core.doc.TableBlock,
                                io.docrefinery.pipeline.table.LlmTableRebuilder.Result>>map(s -> s::rebuild)
                                .orElse(null),
                        session.<java.util.function.Function<io.docrefinery.core.doc.ImageBlock,
                                List<io.docrefinery.pipeline.table.ChartTableExtractor.Chart>>>map(s -> s::charts)
                                .orElse(null));
            } finally {
                session.ifPresent(TableLlmSupport.Session::close);
            }
            List<TableRow> rows = tables.stream().map(TableWorker::row).toList();
            saveMetadata(c, doc, rules);
            if (!store.replace(c.documentId(), c.parsedId(), rows, clock.instant())) {
                log.info("表格入庫結果過期捨棄 document={}", c.documentId());
                return true;
            }
            // 圖表轉出的數據還不在切塊裡（建索引早於表格入庫）：排回重建索引，向量才含圖上的數值
            if (store.requestChartReindex(c.parsedId())) {
                log.info("圖表數據併入切塊，重建索引 parsed={}", c.parsedId());
            }
            log.info("表格入庫完成 document={} tables={} facts={} review={}", c.documentId(), rows.size(),
                    rows.stream().mapToInt(r -> r.facts().size()).sum(),
                    rows.stream().filter(TableRow::needsReview).count());
        } catch (RuntimeException e) {
            String error = e.getClass().getSimpleName() + ": " + e.getMessage();
            log.warn("表格入庫失敗 document={}: {}", c.documentId(), error);
            store.markFailed(c.documentId(),
                    error.length() <= MAX_ERROR_CHARS ? error : error.substring(0, MAX_ERROR_CHARS));
        }
        return true;
    }

    /** 文件層 metadata：依表格規則的樣式抽前幾頁，地區比對專案縣市字典（標準值與同義詞）。 */
    private void saveMetadata(TableClaim c, UnifiedDoc doc, TableRules rules) {
        if (rules.documentMetadata().isEmpty()) {
            return;
        }
        java.util.Map<String, String> regions = new java.util.HashMap<>();
        if (schema != null) {
            schema.dimensions(c.projectId()).stream().filter(d -> d.code().equals("region")).findFirst()
                    .ifPresent(d -> d.values().forEach(v -> {
                        String current = v.replacedBy() == null ? v.value() : v.replacedBy();
                        regions.put(v.value(), current);
                        v.synonyms().forEach(s -> regions.put(s, current));
                    }));
        }
        io.docrefinery.pipeline.table.meta.DocumentMetadataExtractor.Metadata m =
                io.docrefinery.pipeline.table.meta.DocumentMetadataExtractor.extract(doc, rules.documentMetadata(), regions);
        java.util.Map<String, Object> fields = new java.util.LinkedHashMap<>();
        m.evidence().forEach((k, v) -> fields.put(k, java.util.Map.of("source", "RULE", "evidence", v)));
        store.upsertMetadata(c.documentId(), m.title(), m.publisher(), m.publishDate(), m.period(), m.region(),
                tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(fields), clock.instant());
    }

    /** 抽取結果 → 寫入列。 */
    static TableRow row(TableExtractor.ExtractedTable t) {
        BBox b = t.bbox();
        String bbox = b == null ? null
                : "{\"x0\":%s,\"y0\":%s,\"x1\":%s,\"y1\":%s}".formatted(b.x0(), b.y0(), b.x1(), b.y1());
        List<FactRow> facts = t.table().facts().stream().map(TableWorker::fact).toList();
        return new TableRow(t.pageNo(), t.blockId(), bbox, t.title(), t.table().unit(),
                t.classification().typeId(), t.classification().source().name(), t.classification().confidence(),
                t.table().headerRows(), t.table().labelCols(), t.table().issues(), t.needsReview(), facts);
    }

    private static FactRow fact(NormalizedFact f) {
        return new FactRow(f.row(), f.col(), f.rowLabels(), f.colLabels(), f.period(), f.unit(), f.value(), f.raw(),
                f.valid(), f.issue());
    }
}
