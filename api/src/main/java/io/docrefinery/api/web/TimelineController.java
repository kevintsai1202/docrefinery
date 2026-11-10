package io.docrefinery.api.web;

import io.docrefinery.storage.document.DocumentTimelineStore;
import io.docrefinery.storage.document.DocumentTimelineStore.Sample;
import io.docrefinery.storage.document.DocumentTimelineStore.Stage;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 文件處理時間軸（P3-1）：各階段狀態、成果數量與錯誤，一次取得或以 SSE 即時推送。
 * SSE 每 2 秒檢查一次，內容有變才推送；所有階段都結束（完成、失敗、略過）就送 done 並關閉。
 * 之後 Embabel 稽核與查詢 agent 的動作也會加進時間軸。
 */
@RestController
@RequestMapping("/api/v1/documents/{id}")
public class TimelineController {

    private static final Logger log = LoggerFactory.getLogger(TimelineController.class);
    /** 檢查間隔。 */
    private static final Duration POLL = Duration.ofSeconds(2);
    /** 單一連線最長時間（前端斷線後會自動重連）。 */
    private static final Duration MAX = Duration.ofMinutes(30);
    /** 還沒結束的狀態。 */
    private static final Set<String> ACTIVE = Set.of("WAITING", "QUEUED", "RUNNING");

    private final DocumentTimelineStore store;
    /** 每條 SSE 連線一個虛擬執行緒輪詢。 */
    private final ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor();

    public TimelineController(DocumentTimelineStore store) {
        this.store = store;
    }

    /** 一次取得時間軸。 */
    @GetMapping("/timeline")
    public List<Stage> timeline(@PathVariable UUID id) {
        return store.timeline(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到文件：" + id));
    }

    /** 各處理階段最近產出的樣本（每階段最多 8 筆、新的在前），給處理動畫列出實際資料。 */
    @GetMapping("/samples")
    public Map<String, List<Sample>> samples(@PathVariable UUID id) {
        return store.samples(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到文件：" + id));
    }

    /** 即時推送：事件 timeline（階段清單，變動才送）、done（全部結束）。 */
    @GetMapping(value = "/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(@PathVariable UUID id) {
        if (store.timeline(id).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到文件：" + id);
        }
        SseEmitter emitter = new SseEmitter(MAX.toMillis());
        pool.submit(() -> stream(id, emitter));
        return emitter;
    }

    private void stream(UUID id, SseEmitter emitter) {
        List<Stage> last = null;
        long deadline = System.nanoTime() + MAX.toNanos();
        try {
            while (System.nanoTime() < deadline) {
                List<Stage> now = store.timeline(id).orElse(List.of());
                if (!Objects.equals(now, last)) {
                    emitter.send(SseEmitter.event().name("timeline").data(now, MediaType.APPLICATION_JSON));
                    last = now;
                }
                if (now.stream().noneMatch(s -> ACTIVE.contains(s.status()))) {
                    emitter.send(SseEmitter.event().name("done").data("done"));
                    emitter.complete();
                    return;
                }
                Thread.sleep(POLL.toMillis());
            }
            emitter.complete();
        } catch (IOException | IllegalStateException e) {
            // 前端關閉連線
            log.debug("時間軸推送結束 document={}: {}", id, e.toString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            emitter.complete();
        }
    }
}
