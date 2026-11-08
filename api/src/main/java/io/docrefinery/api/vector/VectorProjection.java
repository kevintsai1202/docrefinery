package io.docrefinery.api.vector;

import tagbio.umap.Umap;

/**
 * 把高維向量（切塊 1024 維）降到 3 維給管理介面呈現：用 UMAP（餘弦距離，保留局部鄰近關係，同主題的切塊會聚在一起），
 * 再把座標正規化到 [-1, 1]。點太少（少於 {@value #MIN_UMAP} 個）時 UMAP 不穩定，改排在圓上。
 * 固定亂數種子，同一份資料每次結果相同。
 */
public final class VectorProjection {

    /** 用 UMAP 的最少點數。 */
    static final int MIN_UMAP = 8;
    /** 亂數種子。 */
    private static final long SEED = 42L;

    private VectorProjection() {
    }

    /** 降到 3 維並正規化。 */
    public static float[][] project(float[][] vectors) {
        int n = vectors.length;
        if (n == 0) {
            return new float[0][3];
        }
        float[][] out;
        if (n < MIN_UMAP) {
            out = new float[n][3];
            for (int i = 0; i < n; i++) {
                double a = 2 * Math.PI * i / n;
                out[i] = new float[] {(float) Math.cos(a), (float) Math.sin(a), 0f};
            }
            return out;
        }
        Umap umap = new Umap().setNumberComponents(3).setNumberNearestNeighbours(Math.min(15, n - 1))
                .setMetric("cosine").setMinDist(0.15f).setSeed(SEED).setThreads(1).setVerbose(false);
        out = umap.fitTransform(vectors);
        return normalize(out);
    }

    /**
     * 各軸以範圍中點置中（不用平均：離群的一群不會被推到邊緣），再依最大絕對值縮放到 [-1, 1]
     * （保持長寬比，三軸用同一比例）。
     */
    static float[][] normalize(float[][] coords) {
        float[] min = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE};
        float[] maxv = {-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
        for (float[] c : coords) {
            for (int d = 0; d < 3; d++) {
                min[d] = Math.min(min[d], c[d]);
                maxv[d] = Math.max(maxv[d], c[d]);
            }
        }
        float[] mean = new float[3];
        for (int d = 0; d < 3; d++) {
            mean[d] = (min[d] + maxv[d]) / 2;
        }
        float max = 1e-6f;
        for (float[] c : coords) {
            for (int d = 0; d < 3; d++) {
                c[d] -= mean[d];
                max = Math.max(max, Math.abs(c[d]));
            }
        }
        for (float[] c : coords) {
            for (int d = 0; d < 3; d++) {
                c[d] /= max;
            }
        }
        return coords;
    }
}
