package io.docrefinery.api.vector;

import io.docrefinery.storage.vector.VectorSpaceStore;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 向量空間：專案切塊的 3D 座標（UMAP），切塊有變動時背景重算；點選某點時查真正的 k 近鄰。
 */
public class VectorSpaceService {

    private static final Logger log = LoggerFactory.getLogger(VectorSpaceService.class);
    /** 一次呈現的點數上限（UMAP 與瀏覽器 3D 都吃得消的量）。 */
    static final int MAX_POINTS = 6000;

    private final VectorSpaceStore store;
    private final Clock clock;
    /** 背景處理開關。 */
    private final BooleanSupplier enabled;

    public VectorSpaceService(VectorSpaceStore store, Clock clock, BooleanSupplier enabled) {
        this.store = store;
        this.clock = clock;
        this.enabled = enabled;
    }

    /** 排程：每輪重算一個切塊有變動的專案。 */
    @Scheduled(fixedDelayString = "${docrefinery.worker.poll-interval:5s}")
    public void poll() {
        if (!enabled.getAsBoolean()) {
            return;
        }
        for (UUID p : store.projects()) {
            String fp = store.fingerprint(p);
            if (!store.builtFingerprint(p).map(fp::equals).orElse(false)) {
                rebuild(p);
                return;
            }
        }
    }

    /** 立即重算；回傳點數。 */
    public int rebuild(UUID projectId) {
        String fp = store.fingerprint(projectId);
        List<VectorSpaceStore.Vector> vectors = store.vectors(projectId);
        if (vectors.size() > MAX_POINTS) {
            vectors = vectors.subList(0, MAX_POINTS);
        }
        float[][] input = vectors.stream().map(VectorSpaceStore.Vector::values).toArray(float[][]::new);
        long t0 = System.nanoTime();
        float[][] coords = VectorProjection.project(input);
        store.replace(projectId, vectors.stream().map(VectorSpaceStore.Vector::chunkId).toList(), coords, fp,
                clock.instant());
        log.info("向量空間重算 project={} points={} 耗時 {} ms", projectId, vectors.size(),
                (System.nanoTime() - t0) / 1_000_000);
        return vectors.size();
    }

    /** 頁面資料：建立資訊與點。 */
    public record View(Map<String, Object> build, List<VectorSpaceStore.Point> points) {
    }

    public View view(UUID projectId) {
        return new View(store.buildInfo(projectId).orElse(Map.of()), store.points(projectId, MAX_POINTS));
    }

    /** 真正的 k 近鄰（原始向量餘弦相似度）。 */
    public List<VectorSpaceStore.Neighbor> neighbors(UUID projectId, UUID chunkId, int k) {
        return store.neighbors(projectId, chunkId, Math.max(1, Math.min(k, 50)));
    }
}
