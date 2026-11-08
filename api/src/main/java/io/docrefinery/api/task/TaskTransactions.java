package io.docrefinery.api.task;

import io.docrefinery.api.config.DocrefineryProperties;
import io.docrefinery.core.doc.UnifiedDoc;
import io.docrefinery.core.doc.UnifiedDocJson;
import io.docrefinery.core.task.TaskStatus;
import io.docrefinery.storage.document.DocumentEntity;
import io.docrefinery.storage.document.DocumentHeader;
import io.docrefinery.storage.document.DocumentRepository;
import io.docrefinery.storage.document.ParsedDocumentEntity;
import io.docrefinery.storage.document.ParsedDocumentRepository;
import io.docrefinery.storage.task.ParseTaskBatchEntity;
import io.docrefinery.storage.task.ParseTaskBatchRepository;
import io.docrefinery.storage.task.ParseTaskEntity;
import io.docrefinery.storage.task.ParseTaskRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 解析任務的所有資料庫操作，每個方法一個短交易。
 *
 * <p>獨立成一個 Bean 是刻意的：worker（@Scheduled）與上傳服務從外部呼叫這裡，
 * 交易代理才會生效（同類別自我呼叫 @Transactional 不會開交易）。外部 HTTP 呼叫一律不在這些交易內。
 */
@Service
public class TaskTransactions {

    private final ParseTaskRepository tasks;
    private final ParseTaskBatchRepository batches;
    private final ParsedDocumentRepository documents;
    /** 上傳的文件。 */
    private final DocumentRepository uploads;
    private final Clock clock;
    private final DocrefineryProperties props;

    public TaskTransactions(ParseTaskRepository tasks, ParseTaskBatchRepository batches,
                            ParsedDocumentRepository documents, DocumentRepository uploads, Clock clock,
                            DocrefineryProperties props) {
        this.uploads = uploads;
        this.tasks = tasks;
        this.batches = batches;
        this.documents = documents;
        this.clock = clock;
        this.props = props;
    }

    /**
     * 登記一次上傳（原始檔已存入物件儲存）。依序判斷：同專案已有同內容文件（回傳既有，不新增）→
     * 解析快取命中 → 同檔進行中任務 → 建立新任務。
     *
     * @param engine    解析引擎名稱（快取鍵的一部分）
     * @param projectId 文件所屬專案
     */
    @Transactional
    public UploadOutcome registerUpload(String sourceName, String contentType, long sizeBytes, String sha256,
                                        String objectKey, String engine, UUID projectId) {
        Instant now = clock.instant();
        String tenant = props.tenant();
        // 原則：同專案的重複檔案（內容雜湊相同，不論檔名）不重複上傳，回傳既有文件
        Optional<DocumentEntity> existing = uploads.findFirstByTenantIdAndProjectIdAndSourceSha256OrderByCreatedAtAsc(
                tenant, projectId, sha256);
        if (existing.isPresent()) {
            DocumentEntity d = existing.get();
            ParseTaskEntity task = load(d.getTaskId());
            if (!needsReparse(task)) {
                return new UploadOutcome(d.getId(), projectId, TaskView.of(task), UploadOutcome.Kind.DUPLICATE);
            }
            // 既有文件的解析失敗或結構版本過期：文件 id 不變，改指向新任務（快取命中或重新解析）
            TaskOutcome t = resolveTask(sourceName, contentType, sizeBytes, sha256, objectKey, engine, tenant, now);
            d.relinkTask(t.task().id());
            uploads.save(d);
            return new UploadOutcome(d.getId(), projectId, t.task(), UploadOutcome.Kind.DUPLICATE);
        }
        TaskOutcome t = resolveTask(sourceName, contentType, sizeBytes, sha256, objectKey, engine, tenant, now);
        // 每次上傳都是一份新文件（即使任務或解析結果與先前的上傳共用）
        DocumentEntity doc = uploads.save(DocumentEntity.of(tenant, projectId, sourceName, contentType, sizeBytes,
                sha256, t.task().id(), now));
        return new UploadOutcome(doc.getId(), projectId, t.task(), t.kind());
    }

    /**
     * 重新解析結構版本過期的文件（例如舊版沒有圖片分類，圖表轉不出數據）：文件 id 不變，改指向新任務
     * （已有同檔新版解析時直接沿用快取）。解析完成後，建索引、表格、摘要等下游依新解析結果自動重跑。
     *
     * @param projectId 只處理此專案；null 為全部
     * @return 重新指向新任務的文件 id
     */
    @Transactional
    public List<UUID> reparseOutdated(UUID projectId) {
        Instant now = clock.instant();
        String tenant = props.tenant();
        List<UUID> out = new java.util.ArrayList<>();
        for (DocumentEntity d : uploads.findAll()) {
            if (!tenant.equals(d.getTenantId()) || (projectId != null && !projectId.equals(d.getProjectId()))) {
                continue;
            }
            ParseTaskEntity task = load(d.getTaskId());
            if (task.getStatus() != TaskStatus.PARSED || !needsReparse(task)) {
                continue;
            }
            TaskOutcome t = resolveTask(task.getSourceName(), task.getContentType(), task.getSizeBytes(),
                    task.getSourceSha256(), task.getObjectKey(), task.getEngine(), tenant, now);
            d.relinkTask(t.task().id());
            uploads.save(d);
            out.add(d.getId());
        }
        return out;
    }

    /** 既有任務是否需要重新解析：失敗，或解析結果不是目前的 UnifiedDoc 結構版本。 */
    private boolean needsReparse(ParseTaskEntity task) {
        if (task.getStatus() == TaskStatus.FAILED) {
            return true;
        }
        if (task.getStatus() != TaskStatus.PARSED || task.getParsedDocumentId() == null) {
            return false;
        }
        return documents.findHeaderById(task.getParsedDocumentId())
                .map(h -> !UnifiedDoc.CURRENT_SCHEMA_VERSION.equals(h.schemaVersion())).orElse(true);
    }

    /** 上傳對應的任務與處理方式。 */
    private record TaskOutcome(TaskView task, UploadOutcome.Kind kind) {
    }

    private TaskOutcome resolveTask(String sourceName, String contentType, long sizeBytes, String sha256,
                                    String objectKey, String engine, String tenant, Instant now) {
        Optional<DocumentHeader> cached = documents.findHeaderByCacheKey(
                tenant, sha256, engine, UnifiedDoc.CURRENT_SCHEMA_VERSION);
        if (cached.isPresent()) {
            DocumentHeader doc = cached.get();
            ParseTaskEntity hit = tasks.save(ParseTaskEntity.parsedFromCache(tenant, sourceName, sha256,
                    contentType, sizeBytes, objectKey, engine, doc.id(), doc.pageCount(), now));
            return new TaskOutcome(TaskView.of(hit), UploadOutcome.Kind.CACHE_HIT);
        }
        Optional<ParseTaskEntity> active = tasks.findFirstByTenantIdAndSourceSha256AndStatusInOrderByCreatedAtAsc(
                tenant, sha256, List.of(TaskStatus.QUEUED, TaskStatus.PARSING));
        if (active.isPresent()) {
            return new TaskOutcome(TaskView.of(active.get()), UploadOutcome.Kind.ALREADY_QUEUED);
        }
        DocrefineryProperties.Worker w = props.worker();
        ParseTaskEntity created = tasks.save(ParseTaskEntity.queued(tenant, sourceName, sha256, contentType,
                sizeBytes, objectKey, engine, w.batchSize(), w.maxAttempts(), now));
        return new TaskOutcome(TaskView.of(created), UploadOutcome.Kind.QUEUED);
    }

    /**
     * 認領下一筆任務並取得租約。租約過期被重新認領、但嘗試次數已用完的任務直接轉 FAILED。
     */
    @Transactional
    public Optional<ClaimedTask> claimNext() {
        Instant now = clock.instant();
        while (true) {
            Optional<ParseTaskEntity> next = tasks.lockNextClaimable(now);
            if (next.isEmpty()) {
                return Optional.empty();
            }
            ParseTaskEntity task = next.get();
            if (task.getStatus() == TaskStatus.PARSING && task.attemptsExhausted()) {
                task.failedAttempt("解析租約逾時（worker 可能中斷），且嘗試次數已用完", now);
                continue;
            }
            task.startParsing(now, props.worker().lease());
            return Optional.of(ClaimedTask.of(task));
        }
    }

    /** 記錄總頁數（非 PDF 為 null）。 */
    @Transactional
    public void planPages(UUID taskId, Integer totalPages) {
        load(taskId).planPages(totalPages, clock.instant());
    }

    /** 已存的批次數（決定下一批的序號）。 */
    @Transactional(readOnly = true)
    public int batchCount(UUID taskId) {
        return batches.findByTaskIdOrderByBatchNoAsc(taskId).size();
    }

    /** 存一批結果並更新進度、續租。 */
    @Transactional
    public void saveBatch(UUID taskId, int batchNo, PageRange range, String contentJson) {
        Instant now = clock.instant();
        batches.save(ParseTaskBatchEntity.of(taskId, batchNo, range.first(), range.last(), contentJson, now));
        load(taskId).batchCompleted(range.last(), now, props.worker().lease());
    }

    /** 依序號取出所有批次內容。 */
    @Transactional(readOnly = true)
    public List<String> batchContents(UUID taskId) {
        return batches.findByTaskIdOrderByBatchNoAsc(taskId).stream().map(ParseTaskBatchEntity::getContent).toList();
    }

    /**
     * 完成：寫入解析結果（同快取鍵已存在則沿用）、刪除批次、任務轉 PARSED。
     *
     * @return 解析結果 id
     */
    @Transactional
    public UUID complete(UUID taskId, UnifiedDoc merged) {
        Instant now = clock.instant();
        ParseTaskEntity task = load(taskId);
        // 同快取鍵已有結果（例如並行上傳）就沿用；只查標頭，不讀既有的整份 content
        UUID docId = documents.findHeaderByCacheKey(
                        task.getTenantId(), task.getSourceSha256(), task.getEngine(), merged.schemaVersion())
                .map(DocumentHeader::id)
                .orElseGet(() -> documents.save(ParsedDocumentEntity.of(task.getTenantId(), task.getSourceSha256(),
                        task.getSourceName(), task.getEngine(), merged.engine().version(), merged.schemaVersion(),
                        merged.pageCount(), merged.issues().size(), UnifiedDocJson.write(merged), now)).getId());
        batches.deleteByTaskId(taskId);
        task.completed(docId, now);
        return docId;
    }

    /** 本次嘗試失敗：未達上限退回排隊（保留已完成批次），達上限轉 FAILED。 */
    @Transactional
    public void fail(UUID taskId, String error) {
        load(taskId).failedAttempt(error, clock.instant());
    }

    /** 查任務。 */
    @Transactional(readOnly = true)
    public Optional<TaskView> find(UUID taskId) {
        return tasks.findById(taskId).filter(t -> t.getTenantId().equals(props.tenant())).map(TaskView::of);
    }

    /** 取解析結果 JSON。 */
    @Transactional(readOnly = true)
    public Optional<String> documentContent(UUID documentId) {
        return documents.findById(documentId).filter(d -> d.getTenantId().equals(props.tenant()))
                .map(ParsedDocumentEntity::getContent);
    }

    private ParseTaskEntity load(UUID taskId) {
        return tasks.findById(taskId).orElseThrow(() -> new IllegalStateException("任務不存在：" + taskId));
    }
}
