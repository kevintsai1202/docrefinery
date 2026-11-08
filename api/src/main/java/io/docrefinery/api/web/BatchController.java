package io.docrefinery.api.web;

import io.docrefinery.api.batch.BatchService;
import io.docrefinery.api.batch.BatchService.BatchView;
import io.docrefinery.api.batch.BatchService.Created;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 批次任務：建立（重新摘要）、列出、單筆明細，以及 SSE 即時推送專案的批次進度。
 * 重新對齊的批次由修改定義或字典時自動建立。
 */
@RestController
@RequestMapping("/api/v1/projects/{id}/batches")
public class BatchController {

    private static final Logger log = LoggerFactory.getLogger(BatchController.class);
    private static final Duration POLL = Duration.ofSeconds(2);
    private static final Duration MAX = Duration.ofMinutes(30);
    /** 列出與推送的批次數上限。 */
    private static final int LIMIT = 20;

    private final BatchService batches;
    private final io.docrefinery.api.project.ProjectService projects;
    private final ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor();

    public BatchController(BatchService batches, io.docrefinery.api.project.ProjectService projects) {
        this.batches = batches;
        this.projects = projects;
    }

    /**
     * 建立批次的輸入。
     *
     * @param kind            REDIGEST
     * @param documents       指定文件（可省略）
     * @param onlyNeedsReview 未指定文件時，只處理含待審摘要的文件
     */
    public record CreateRequest(String kind, List<UUID> documents, Boolean onlyNeedsReview) {
    }

    @PostMapping
    public Created create(@PathVariable UUID id, @RequestBody CreateRequest body,
            @RequestParam(required = false) String actor) {
        requireProject(id);
        if (!"REDIGEST".equals(body.kind())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "目前只支援 REDIGEST（重新對齊由修改定義時自動建立）");
        }
        return batches.redigest(id, body.documents(), Boolean.TRUE.equals(body.onlyNeedsReview()), actor);
    }

    @GetMapping
    public List<BatchView> list(@PathVariable UUID id) {
        requireProject(id);
        return batches.list(id, LIMIT);
    }

    @GetMapping("/{batchId}")
    public BatchView get(@PathVariable UUID id, @PathVariable UUID batchId) {
        return batches.get(batchId).filter(b -> b.batch().projectId().equals(id))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到批次：" + batchId));
    }

    /** 即時推送：事件 batches（專案的批次清單，有變才送）。 */
    @GetMapping(value = "/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(@PathVariable UUID id) {
        requireProject(id);
        SseEmitter emitter = new SseEmitter(MAX.toMillis());
        pool.submit(() -> stream(id, emitter));
        return emitter;
    }

    private void stream(UUID id, SseEmitter emitter) {
        List<BatchView> last = null;
        long deadline = System.nanoTime() + MAX.toNanos();
        try {
            while (System.nanoTime() < deadline) {
                List<BatchView> now = batches.list(id, LIMIT);
                if (!Objects.equals(now, last)) {
                    emitter.send(SseEmitter.event().name("batches").data(now, MediaType.APPLICATION_JSON));
                    last = now;
                }
                Thread.sleep(POLL.toMillis());
            }
            emitter.complete();
        } catch (IOException | IllegalStateException e) {
            log.debug("批次推送結束 project={}: {}", id, e.toString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            emitter.complete();
        }
    }

    private void requireProject(UUID id) {
        if (projects.find(id).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到專案：" + id);
        }
    }
}
