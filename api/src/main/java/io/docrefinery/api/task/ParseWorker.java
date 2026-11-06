package io.docrefinery.api.task;

import io.docrefinery.adapters.pdf.PdfPageCounter;
import io.docrefinery.core.doc.UnifiedDoc;
import io.docrefinery.core.doc.UnifiedDocJson;
import io.docrefinery.core.doc.UnifiedDocs;
import io.docrefinery.core.parse.ParseOptions;
import io.docrefinery.core.parse.ParseSource;
import io.docrefinery.core.parse.ParserAdapter;
import io.docrefinery.core.storage.ObjectStore;
import java.util.List;
import java.util.OptionalInt;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

    public ParseWorker(TaskTransactions tx, ObjectStore store, ParserAdapter parser, ImageOffloader images) {
        this.tx = tx;
        this.store = store;
        this.parser = parser;
        this.images = images;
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

            int batchNo = tx.batchCount(task.id());
            if (totalPages == null) {
                // 非 PDF（或無法讀頁數）：整份一次解析
                if (batchNo == 0) {
                    UnifiedDoc doc = images.offload(parser.parse(source, ParseOptions.DEFAULT));
                    tx.saveBatch(task.id(), 0, new PageRange(1, Math.max(1, doc.pageCount())),
                            UnifiedDocJson.write(doc));
                }
            } else {
                for (PageRange range : BatchPlan.remaining(totalPages, task.batchSize(), task.pagesDone())) {
                    UnifiedDoc doc = images.offload(
                            parser.parse(source, ParseOptions.pages(range.first(), range.last())));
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
