package io.docrefinery.api.index;

import io.docrefinery.pipeline.digest.DocumentDigester;
import io.docrefinery.storage.chunk.ChunkDigestStore;
import io.docrefinery.storage.chunk.ChunkDigestStore.DigestChunk;
import io.docrefinery.storage.chunk.ChunkDigestStore.DigestRow;
import io.docrefinery.storage.chunk.ChunkDigestStore.StoredDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 背景章節與文件摘要：建完索引的解析結果（digest_status=PENDING）以 LLM 摘要章節、合成文件摘要、
 * Jev 檢查品質（不合格重寫一次）並向量化。
 * 流程：交易內領取（租約）→ 交易外呼叫 LLM、Jev 與向量模型 → 交易內整批寫入（途中被重建索引則捨棄）。
 * 沒有待摘要的文件時，補檢查尚未做品質檢查的既有摘要（只呼叫 Jev，不重做摘要）。
 */
public class DigestWorker {

    private static final Logger log = LoggerFactory.getLogger(DigestWorker.class);
    private static final int MAX_ERROR_CHARS = 2000;

    private final ChunkDigestStore store;
    /** 依解析結果 id 建立摘要器（選項由設定頁即時讀取；Jev 稽核帶關聯 id）。 */
    private final Function<UUID, DocumentDigester> digester;
    /** 是否啟用（設定 digest.enabled）。 */
    private final BooleanSupplier enabled;
    private final Clock clock;
    private final Duration lease;
    private final String embeddingModel;
    /** 寫入摘要紀錄的 LLM 名稱。 */
    private final String model;
    /** 摘要前的切塊轉換（把只有結構的表格切塊換成含數值的完整表格）；預設不轉換。 */
    private java.util.function.BiFunction<UUID, List<DigestChunk>, List<DigestChunk>> input = (id, chunks) -> chunks;

    /** 設定摘要前的切塊轉換。 */
    public DigestWorker withInput(java.util.function.BiFunction<UUID, List<DigestChunk>, List<DigestChunk>> input) {
        this.input = input;
        return this;
    }

    public DigestWorker(ChunkDigestStore store, Function<UUID, DocumentDigester> digester, BooleanSupplier enabled,
            Clock clock, Duration lease, String embeddingModel, String model) {
        this.store = store;
        this.digester = digester;
        this.enabled = enabled;
        this.clock = clock;
        this.lease = lease;
        this.embeddingModel = embeddingModel;
        this.model = model;
    }

    /**
     * 處理一份待摘要的解析結果；沒有時補檢查一份既有摘要的品質。
     *
     * @return 有處理（不論成敗）為 true
     */
    public boolean runOnce() {
        if (!enabled.getAsBoolean()) {
            return false;
        }
        Optional<UUID> claimed = store.claimPending(clock.instant(), lease);
        if (claimed.isEmpty()) {
            return backfillQuality();
        }
        UUID id = claimed.get();
        try {
            long start = System.nanoTime();
            List<DigestRow> rows = digester.apply(id).digest(id, input.apply(id, store.chunks(id)));
            if (!store.replace(id, rows, embeddingModel, model, clock.instant())) {
                log.info("章節摘要結果過期捨棄 parsedDocument={}", id);
                return true;
            }
            log.info("章節摘要完成 parsedDocument={} sections={} 重寫={} 待審={} 耗時={}ms", id,
                    Math.max(0, rows.size() - 1), rows.stream().filter(DigestRow::rewritten).count(),
                    rows.stream().filter(DigestRow::needsReview).count(), (System.nanoTime() - start) / 1_000_000);
        } catch (RuntimeException e) {
            String error = e.getClass().getSimpleName() + ": " + e.getMessage();
            log.warn("章節摘要失敗 parsedDocument={}: {}", id, error);
            store.markFailed(id, error.length() <= MAX_ERROR_CHARS ? error : error.substring(0, MAX_ERROR_CHARS));
        }
        return true;
    }

    /**
     * 補檢查一份解析結果中尚未檢查品質的摘要（只呼叫 Jev；不合格只標待審，不重寫）。
     *
     * @return 有處理為 true
     */
    boolean backfillQuality() {
        Optional<UUID> doc = store.uncheckedDocument();
        if (doc.isEmpty()) {
            return false;
        }
        UUID id = doc.get();
        DocumentDigester d = digester.apply(id);
        if (!d.checksQuality()) {
            return false;
        }
        try {
            List<StoredDigest> digests = store.list(id);
            Map<UUID, DigestChunk> chunks = new HashMap<>();
            input.apply(id, store.chunks(id)).forEach(c -> chunks.put(c.id(), c));
            // 文件摘要的判斷原文 = 各章節摘要（與產生時相同）
            List<String> sectionParts = new ArrayList<>();
            digests.stream().filter(g -> ChunkDigestStore.SECTION.equals(g.level())).forEach(g -> sectionParts.add(
                    "【" + DocumentDigester.title(g.headingPath()) + "】\n" + g.content()));
            int checked = 0;
            int review = 0;
            for (StoredDigest g : digests) {
                if (g.support() != null) {
                    continue;
                }
                String source = ChunkDigestStore.DOCUMENT.equals(g.level()) ? String.join("\n\n", sectionParts)
                        : DocumentDigester.sectionSource(g.chunkIds().stream().map(chunks::get)
                                .filter(java.util.Objects::nonNull).toList());
                DocumentDigester.Result r = source.equals(g.content())
                        ? null : d.check(g.content(), source);
                if (r == null) {
                    // 原文即摘要（短章節）或單一章節文件與章節相同
                    store.updateQuality(g.id(), 1.0, 1.0, false);
                } else {
                    store.updateQuality(g.id(), r.support(), r.coverage(), r.needsReview());
                    review += r.needsReview() ? 1 : 0;
                }
                checked++;
            }
            log.info("摘要品質補檢查 parsedDocument={} checked={} 待審={}", id, checked, review);
        } catch (RuntimeException e) {
            // 補檢查失敗不改摘要狀態；標成 0 分待審避免無限重試同一份
            log.warn("摘要品質補檢查失敗 parsedDocument={}: {}", id, e.getMessage());
            store.list(id).stream().filter(g -> g.support() == null)
                    .forEach(g -> store.updateQuality(g.id(), 0, 0, true));
        }
        return true;
    }
}
