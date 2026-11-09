package io.docrefinery.api.task;

import io.docrefinery.adapters.pdf.PdfPageCounter;
import io.docrefinery.adapters.pdf.PageLayoutProbe;
import io.docrefinery.adapters.text.OcrTextNormalizer;
import io.docrefinery.api.config.DocrefineryProperties;
import io.docrefinery.core.doc.UnifiedDoc;
import io.docrefinery.core.doc.UnifiedDocJson;
import io.docrefinery.core.doc.ColumnLayout;
import io.docrefinery.core.doc.UnifiedDocs;
import io.docrefinery.core.parse.ParseOptions;
import io.docrefinery.core.parse.ParseSource;
import io.docrefinery.core.parse.ParserAdapter;
import io.docrefinery.core.storage.ObjectStore;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 背景解析 worker：認領任務 → 取原始檔 → 分批呼叫解析引擎 → 圖片移到物件儲存 → 合併 → 完成。
 *
 * <p>本類別不開交易；所有資料庫操作透過 {@link TaskTransactions} 的短交易進行，
 * 呼叫解析引擎（可能數分鐘）時不持有資料庫連線或鎖。排程由 {@link ParseWorkerScheduler} 觸發。
 */
@Component
public class ParseWorker {

    /** 用原文組圖說（圖號對應說明書的圖式說明＋圖片類型＋圖內標示）。 */
    private static final io.docrefinery.pipeline.figure.FigureCaptionEnricher FIGURES =
            new io.docrefinery.pipeline.figure.FigureCaptionEnricher();
    private static final Logger log = LoggerFactory.getLogger(ParseWorker.class);

    private final TaskTransactions tx;
    private final ObjectStore store;
    private final ParserAdapter parser;
    /** 內嵌圖片改存物件儲存，確保圖片不進資料庫。 */
    private final ImageOffloader images;
    /** 是否把掃描頁的 OCR 簡體字轉成繁體。 */
    /** OCR 簡轉繁開關（每次解析讀取，可在設定頁調整）。 */
    private final java.util.function.BooleanSupplier ocrToTraditional;
    /** 全頁影像頁的文字層至少幾字才不 OCR（每次解析讀取）。 */
    private final java.util.function.IntSupplier textLayerMinChars;
    /** 分欄偵測：每欄內容至少佔頁高的比例（0..1，每次解析讀取）。 */
    private final java.util.function.DoubleSupplier columnMinHeight;
    /** 文字層頁是否依 PDF 文字座標還原逐列清單（每次解析讀取）。 */
    private final java.util.function.BooleanSupplier restoreRows;

    /** Spring 使用：OCR 轉繁設定取自 {@code docrefinery.ocr.to-traditional}。 */
    @Autowired
    public ParseWorker(TaskTransactions tx, ObjectStore store, ParserAdapter parser, ImageOffloader images,
                       io.docrefinery.api.settings.RuntimeSettings settings) {
        this(tx, store, parser, images, settings::ocrToTraditional, settings::textLayerMinChars,
                settings::columnMinHeight, settings::restoreRows);
    }

    public ParseWorker(TaskTransactions tx, ObjectStore store, ParserAdapter parser, ImageOffloader images,
                       boolean ocrToTraditional) {
        this(tx, store, parser, images, () -> ocrToTraditional, () -> 300, () -> 0.25, () -> true);
    }

    public ParseWorker(TaskTransactions tx, ObjectStore store, ParserAdapter parser, ImageOffloader images,
                       java.util.function.BooleanSupplier ocrToTraditional,
                       java.util.function.IntSupplier textLayerMinChars) {
        this(tx, store, parser, images, ocrToTraditional, textLayerMinChars, () -> 0.25, () -> true);
    }

    public ParseWorker(TaskTransactions tx, ObjectStore store, ParserAdapter parser, ImageOffloader images,
                       java.util.function.BooleanSupplier ocrToTraditional,
                       java.util.function.IntSupplier textLayerMinChars,
                       java.util.function.DoubleSupplier columnMinHeight,
                       java.util.function.BooleanSupplier restoreRows) {
        this.textLayerMinChars = textLayerMinChars;
        this.columnMinHeight = columnMinHeight;
        this.restoreRows = restoreRows;
        this.tx = tx;
        this.store = store;
        this.parser = parser;
        this.images = images;
        this.ocrToTraditional = ocrToTraditional;
    }

    /** 解析完成前的公式轉錄（只對 PDF；預設不處理）。 */
    @FunctionalInterface
    public interface FormulaStep {
        /**
         * @param doc    合併後的整份文件
         * @param pdf    原檔
         * @param taskId 解析任務 id（稽核關聯用）
         */
        UnifiedDoc apply(UnifiedDoc doc, byte[] pdf, java.util.UUID taskId);
    }

    /** 公式轉錄（有 LLM 時由設定注入；沒有就原樣）。 */
    private FormulaStep formulas = (doc, pdf, taskId) -> doc;

    /** 注入公式轉錄步驟（沒有 LLM 金鑰時不會有這個 bean）。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setFormulas(FormulaStep formulas) {
        this.formulas = formulas;
    }

    /**
     * 處理至多一筆任務。
     *
     * @return 是否有認領到任務
     */
    public boolean runOnce() {
        return tx.claimNext().map(task -> {
            process(task);
            return true;
        }).orElse(false);
    }

    /** 引擎結果的後處理：掃描頁 OCR 簡轉繁、圖片移到物件儲存。 */
    private UnifiedDoc postProcess(UnifiedDoc doc, Set<Integer> scanned, ClaimedTask task) {
        Set<Integer> pages = isImage(task) && ocrToTraditional.getAsBoolean()
                ? doc.pages().stream().map(p -> p.pageNo()).collect(Collectors.toSet())
                : scanned;
        return images.offload(OcrTextNormalizer.toTraditional(doc, pages));
    }

    /**
     * 頁範圍內依「需不需要 OCR」拆成連續子段；沒有版面資訊（非 PDF、無法讀取）時整段 OCR。
     */
    static List<PageRun> runs(PageRange range, List<PageLayoutProbe.PageLayout> layouts, int minChars) {
        List<PageRun> out = new ArrayList<>();
        int start = range.first();
        boolean ocr = needsOcr(range.first(), layouts, minChars);
        for (int p = range.first() + 1; p <= range.last(); p++) {
            boolean o = needsOcr(p, layouts, minChars);
            if (o != ocr) {
                out.add(new PageRun(new PageRange(start, p - 1), ocr));
                start = p;
                ocr = o;
            }
        }
        out.add(new PageRun(new PageRange(start, range.last()), ocr));
        return out;
    }

    private static boolean needsOcr(int page, List<PageLayoutProbe.PageLayout> layouts, int minChars) {
        return page > layouts.size() || layouts.get(page - 1).needsOcr(minChars);
    }

    /** 一段連續頁與其 OCR 旗標。 */
    record PageRun(PageRange range, boolean ocr) {
    }

    private static boolean isImage(ClaimedTask task) {
        return task.contentType() != null && task.contentType().startsWith("image/");
    }

    /** 處理單一任務；任何例外都記為本次嘗試失敗，由交易層決定重試或 FAILED。 */
    private void process(ClaimedTask task) {
        log.info("開始解析任務 {}（{}，第 {} 次嘗試，已完成到第 {} 頁）",
                task.id(), task.sourceName(), task.attempt(), task.pagesDone());
        try {
            byte[] content = store.get(task.objectKey())
                    .orElseThrow(() -> new IllegalStateException("物件儲存找不到原始檔：" + task.objectKey()));
            ParseSource source = new ParseSource(task.sourceName(), content);

            Integer totalPages = task.totalPages();
            if (totalPages == null) {
                OptionalInt counted = PdfPageCounter.count(content);
                totalPages = counted.isPresent() ? counted.getAsInt() : null;
                tx.planPages(task.id(), totalPages);
            }

            // 逐頁版面探測（一次）：決定每頁要不要 OCR，以及哪些是沒有文字層的掃描頁
            List<PageLayoutProbe.PageLayout> layouts = PageLayoutProbe.probe(content);
            int minChars = textLayerMinChars.getAsInt();
            // OCR 後處理只套用在掃描頁（沒有文字層）；圖片檔整份都是 OCR；Office 檔是原生文字，不轉
            Set<Integer> scanned = ocrToTraditional.getAsBoolean() ? PageLayoutProbe.scannedPages(layouts) : Set.of();

            int batchNo = tx.batchCount(task.id());
            if (totalPages == null) {
                // 非 PDF（或無法讀頁數）：整份一次解析
                if (batchNo == 0) {
                    UnifiedDoc doc = postProcess(parser.parse(source, ParseOptions.DEFAULT), scanned, task);
                    tx.saveBatch(task.id(), 0, new PageRange(1, Math.max(1, doc.pageCount())),
                            UnifiedDocJson.write(doc));
                }
            } else {
                for (PageRange batch : BatchPlan.remaining(totalPages, task.batchSize(), task.pagesDone())) {
                    // 同一批內依 OCR 需求拆成子段（例如專利的說明書頁用文字層、圖式頁 OCR）
                    for (PageRun run : runs(batch, layouts, minChars)) {
                        PageRange range = run.range();
                        UnifiedDoc parsed = parser.parse(source,
                                new ParseOptions(range.first(), range.last(), run.ocr()));
                        if (!run.ocr() && restoreRows.getAsBoolean()) {
                            // 文字層頁：依 PDF 文字座標把被拆散的清單還原成一列一筆
                            try {
                                parsed = io.docrefinery.adapters.pdf.TextLayerRows.restore(content, parsed,
                                        java.util.stream.IntStream.rangeClosed(range.first(), range.last()).boxed()
                                                .collect(Collectors.toSet()));
                            } catch (Exception e) {
                                // 盡力而為：讀不到文字座標就沿用引擎結果，不讓任務失敗
                                log.warn("任務 {} 第 {}-{} 頁清單還原略過：{}", task.id(), range.first(), range.last(),
                                        e.toString());
                            }
                        }
                        UnifiedDoc doc = postProcess(parsed, scanned, task);
                        tx.saveBatch(task.id(), batchNo++, range, UnifiedDocJson.write(doc));
                        log.info("任務 {} 完成第 {}-{} 頁（{}）", task.id(), range.first(), range.last(),
                                run.ocr() ? "OCR" : "文字層");
                    }
                }
            }

            List<UnifiedDoc> parts = tx.batchContents(task.id()).stream().map(UnifiedDocJson::read).toList();
            // 合併後才組圖說：專利的圖式頁與說明書的圖式說明通常在不同批次
            // 分欄偵測放最後：前面各步驟重建 Page 時不必顧及 layout
            UnifiedDoc merged = UnifiedDocs.merge(parts);
            if (totalPages != null) {
                // 公式看圖轉 LaTeX（整份一次，共用一個 PDF 工作階段）；失敗不影響解析完成
                try {
                    merged = formulas.apply(merged, content, task.id());
                } catch (RuntimeException e) {
                    log.warn("任務 {} 公式轉錄略過：{}", task.id(), e.toString());
                }
            }
            tx.complete(task.id(), ColumnLayout.annotate(FIGURES.enrich(merged), columnMinHeight.getAsDouble()));
            log.info("任務 {} 解析完成", task.id());
        } catch (Exception e) {
            log.warn("任務 {} 解析失敗：{}", task.id(), e.toString());
            tx.fail(task.id(), e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }
}
