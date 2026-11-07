package io.docrefinery.api.task;

import io.docrefinery.adapters.pdf.PdfPageCounter;
import io.docrefinery.adapters.pdf.ScannedPageDetector;
import io.docrefinery.adapters.text.OcrTextNormalizer;
import io.docrefinery.api.config.DocrefineryProperties;
import io.docrefinery.core.doc.UnifiedDoc;
import io.docrefinery.core.doc.UnifiedDocJson;
import io.docrefinery.core.doc.UnifiedDocs;
import io.docrefinery.core.parse.ParseOptions;
import io.docrefinery.core.parse.ParseSource;
import io.docrefinery.core.parse.ParserAdapter;
import io.docrefinery.core.storage.ObjectStore;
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

    private static final Logger log = LoggerFactory.getLogger(ParseWorker.class);

    private final TaskTransactions tx;
    private final ObjectStore store;
    private final ParserAdapter parser;
    /** 內嵌圖片改存物件儲存，確保圖片不進資料庫。 */
    private final ImageOffloader images;
    /** 是否把掃描頁的 OCR 簡體字轉成繁體。 */
    /** OCR 簡轉繁開關（每次解析讀取，可在設定頁調整）。 */
    private final java.util.function.BooleanSupplier ocrToTraditional;

    /** Spring 使用：OCR 轉繁設定取自 {@code docrefinery.ocr.to-traditional}。 */
    @Autowired
    public ParseWorker(TaskTransactions tx, ObjectStore store, ParserAdapter parser, ImageOffloader images,
                       io.docrefinery.api.settings.RuntimeSettings settings) {
        this(tx, store, parser, images, (java.util.function.BooleanSupplier) settings::ocrToTraditional);
    }

    public ParseWorker(TaskTransactions tx, ObjectStore store, ParserAdapter parser, ImageOffloader images,
                       boolean ocrToTraditional) {
        this(tx, store, parser, images, (java.util.function.BooleanSupplier) () -> ocrToTraditional);
    }

    public ParseWorker(TaskTransactions tx, ObjectStore store, ParserAdapter parser, ImageOffloader images,
                       java.util.function.BooleanSupplier ocrToTraditional) {
        this.tx = tx;
        this.store = store;
        this.parser = parser;
        this.images = images;
        this.ocrToTraditional = ocrToTraditional;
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

    /** PDF 的掃描頁；其他格式回傳空集合（圖片在 postProcess 另行處理）。 */
    private static Set<Integer> scannedPages(ClaimedTask task, byte[] content) {
        return PdfPageCounter.isPdf(content) ? ScannedPageDetector.scannedPages(content) : Set.of();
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

            // OCR 後處理只套用在掃描頁（沒有文字層）；圖片檔整份都是 OCR；Office 檔是原生文字，不轉
            Set<Integer> scanned = ocrToTraditional.getAsBoolean() ? scannedPages(task, content) : Set.of();

            int batchNo = tx.batchCount(task.id());
            if (totalPages == null) {
                // 非 PDF（或無法讀頁數）：整份一次解析
                if (batchNo == 0) {
                    UnifiedDoc doc = postProcess(parser.parse(source, ParseOptions.DEFAULT), scanned, task);
                    tx.saveBatch(task.id(), 0, new PageRange(1, Math.max(1, doc.pageCount())),
                            UnifiedDocJson.write(doc));
                }
            } else {
                for (PageRange range : BatchPlan.remaining(totalPages, task.batchSize(), task.pagesDone())) {
                    UnifiedDoc doc = postProcess(
                            parser.parse(source, ParseOptions.pages(range.first(), range.last())), scanned, task);
                    tx.saveBatch(task.id(), batchNo++, range, UnifiedDocJson.write(doc));
                    log.info("任務 {} 完成第 {}-{} 頁", task.id(), range.first(), range.last());
                }
            }

            List<UnifiedDoc> parts = tx.batchContents(task.id()).stream().map(UnifiedDocJson::read).toList();
            tx.complete(task.id(), UnifiedDocs.merge(parts));
            log.info("任務 {} 解析完成", task.id());
        } catch (Exception e) {
            log.warn("任務 {} 解析失敗：{}", task.id(), e.toString());
            tx.fail(task.id(), e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }
}
