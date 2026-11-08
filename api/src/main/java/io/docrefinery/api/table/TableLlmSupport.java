package io.docrefinery.api.table;

import io.docrefinery.adapters.pdf.PdfRegions;
import io.docrefinery.api.settings.RuntimeSettings;
import io.docrefinery.core.doc.BBox;
import io.docrefinery.core.doc.TableBlock;
import io.docrefinery.core.storage.ObjectStore;
import io.docrefinery.llm.audit.AiCallRecord;
import io.docrefinery.llm.chat.LlmGateway;
import io.docrefinery.llm.chat.ModelRole;
import io.docrefinery.core.doc.ImageBlock;
import io.docrefinery.pipeline.table.ChartTableExtractor;
import io.docrefinery.pipeline.table.LlmTableRebuilder;
import io.docrefinery.storage.ai.AiResultCacheStore;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 表格 LLM 重建的 api 端：取原檔（物件儲存）→ PDFBox 依表格範圍取文字或截圖 → 經 LlmGateway 呼叫（結果快取）。
 * 一份文件開一個 {@link Session}，文件內各表共用，用完關閉。
 */
public class TableLlmSupport {

    private static final Logger log = LoggerFactory.getLogger(TableLlmSupport.class);
    /** 截圖長邊上限（多數視覺模型與 Jev 的上限）。 */
    static final int MAX_IMAGE_SIDE = 1568;
    private static final String PURPOSE_TEXT = "table-rebuild-text";
    private static final String PURPOSE_IMAGE = "table-rebuild-image";
    private static final String PURPOSE_CHART = "chart-extract";

    private final JdbcClient jdbc;
    private final ObjectStore objects;
    private final LlmGateway gateway;
    private final AiResultCacheStore cache;
    private final RuntimeSettings settings;
    private final Clock clock;
    /** LLM 模型名稱（快取鍵的一部分）。 */
    private final String model;
    private final LlmTableRebuilder rebuilder = new LlmTableRebuilder();
    private final ChartTableExtractor charts = new ChartTableExtractor();

    public TableLlmSupport(JdbcClient jdbc, ObjectStore objects, LlmGateway gateway, AiResultCacheStore cache,
                           RuntimeSettings settings, Clock clock, String model) {
        this.jdbc = jdbc;
        this.objects = objects;
        this.gateway = gateway;
        this.cache = cache;
        this.settings = settings;
        this.clock = clock;
        this.model = model;
    }

    /**
     * 開始處理一份文件；模式為 OFF 或取不到原檔（非 PDF）時回傳 empty（沿用 docling）。
     */
    public Optional<Session> open(UUID documentId, UUID projectId) {
        LlmTableRebuilder.Mode mode = LlmTableRebuilder.Mode.valueOf(
                settings.raw("table.llm-extraction", projectId));
        boolean charts = settings.getBool("table.chart-extraction", projectId);
        if (mode == LlmTableRebuilder.Mode.OFF && !charts) {
            return Optional.empty();
        }
        Optional<String> key = jdbc.sql("""
                SELECT t.object_key FROM document d JOIN parse_task t ON t.id = d.task_id
                WHERE d.id = ? AND lower(t.source_name) LIKE '%.pdf'
                """).param(documentId).query(String.class).optional();
        Optional<byte[]> pdf = key.flatMap(objects::get);
        if (pdf.isEmpty()) {
            return Optional.empty();
        }
        try {
            LlmTableRebuilder.Options options = new LlmTableRebuilder.Options(mode,
                    settings.getDouble("table.llm-verify-min-rows", projectId),
                    settings.getDouble("table.llm-scan-agreement", projectId));
            ChartTableExtractor.Options chartOptions = charts ? new ChartTableExtractor.Options(
                    settings.getDouble("table.chart-min-class-confidence", projectId),
                    settings.getDouble("table.chart-label-match", projectId)) : null;
            return Optional.of(new Session(PdfRegions.open(pdf.get()), options, chartOptions,
                    "document:" + documentId));
        } catch (IOException e) {
            log.warn("表格 LLM 重建略過 document={}：讀不到 PDF（{}）", documentId, e.toString());
            return Optional.empty();
        }
    }

    /** 一份文件的重建工作階段。 */
    public final class Session implements AutoCloseable {

        private final PdfRegions pdf;
        private final LlmTableRebuilder.Options options;
        /** 圖表轉數據的選項；null 表示關閉。 */
        private final ChartTableExtractor.Options chartOptions;
        private final String correlationId;

        Session(PdfRegions pdf, LlmTableRebuilder.Options options, ChartTableExtractor.Options chartOptions,
                String correlationId) {
            this.pdf = pdf;
            this.options = options;
            this.chartOptions = chartOptions;
            this.correlationId = correlationId;
        }

        /** 圖表轉數據（關閉或不是圖表時為空清單）；失敗只記 log，不影響表格入庫。 */
        public List<ChartTableExtractor.Chart> charts(ImageBlock img) {
            if (chartOptions == null || !ChartTableExtractor.isCandidate(img, chartOptions)) {
                return List.of();
            }
            try {
                List<ChartTableExtractor.Chart> out = charts.extract(img, (page, box) -> {
                    try {
                        return pdf.cropPng(page, box, MAX_IMAGE_SIDE, 0.01);
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                }, (prompt, png, corr) -> cached(PURPOSE_CHART, ChartTableExtractor.PROMPT_VERSION,
                        prompt + "\n" + AiCallRecord.sha256Bytes(png),
                        () -> gateway.textWithImage(ModelRole.EXTRACTION, PURPOSE_CHART, prompt, png, "image/png",
                                corr)), chartOptions, correlationId);
                log.info("圖表轉數據 page={} image={}：{} 張表", img.pageNo(), img.id(), out.size());
                return out;
            } catch (RuntimeException e) {
                log.warn("圖表轉數據失敗 page={} image={}：{}", img.pageNo(), img.id(), e.toString());
                return List.of();
            }
        }

        /** 重建一張表；null 表示沿用原表。 */
        public LlmTableRebuilder.Result rebuild(TableBlock t) {
            LlmTableRebuilder.Result r = rebuilder.rebuild(t, source(), llm(), options, correlationId);
            if (r != null) {
                log.info("表格 LLM 重建 page={} block={}：{}", t.pageNo(), t.id(), r.issue());
            }
            return r;
        }

        private LlmTableRebuilder.Source source() {
            return new LlmTableRebuilder.Source() {
                @Override
                public List<String> lines(int pageNo, BBox box) {
                    try {
                        return pdf.lines(pageNo, box);
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                }

                @Override
                public List<String> pageLines(int pageNo) {
                    try {
                        return pdf.pageLines(pageNo);
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                }

                @Override
                public byte[] crop(int pageNo, BBox box) {
                    try {
                        return pdf.cropPng(pageNo, box, MAX_IMAGE_SIDE, 0.02);
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                }
            };
        }

        /** 經 LlmGateway，結果依（提示詞版本、輸入或圖片雜湊）快取：重新抽取時不重複呼叫。 */
        private LlmTableRebuilder.Llm llm() {
            return new LlmTableRebuilder.Llm() {
                @Override
                public String text(String prompt, String correlationId) {
                    return cached(PURPOSE_TEXT, LlmTableRebuilder.PROMPT_VERSION, prompt, () -> gateway.text(ModelRole.EXTRACTION, PURPOSE_TEXT, prompt,
                            correlationId));
                }

                @Override
                public String image(String prompt, byte[] png, String correlationId) {
                    return cached(PURPOSE_IMAGE, LlmTableRebuilder.PROMPT_VERSION,
                            prompt + "\n" + AiCallRecord.sha256Bytes(png),
                            () -> gateway.textWithImage(ModelRole.EXTRACTION, PURPOSE_IMAGE, prompt, png, "image/png",
                                    correlationId));
                }
            };
        }

        private String cached(String purpose, String version, String input,
                java.util.function.Supplier<String> call) {
            String key = AiResultCacheStore.key("table-rebuild", model, purpose, version, input);
            Optional<String> hit = cache.get(key, clock.instant());
            if (hit.isPresent()) {
                return hit.get();
            }
            String result = call.get();
            cache.put(key, "table-rebuild", model, purpose, result, clock.instant());
            return result;
        }

        @Override
        public void close() {
            try {
                pdf.close();
            } catch (IOException e) {
                log.debug("關閉 PDF 失敗：{}", e.toString());
            }
        }
    }
}
