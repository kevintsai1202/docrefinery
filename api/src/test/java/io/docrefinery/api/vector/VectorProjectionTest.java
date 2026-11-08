package io.docrefinery.api.vector;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Random;
import org.junit.jupiter.api.Test;

/** 降維：兩群向量降到 3 維後仍分開；座標在 [-1, 1]；結果固定；點太少時排在圓上。 */
class VectorProjectionTest {

    /** 兩群各 20 個 32 維向量（中心不同、加小雜訊）。 */
    private static float[][] clusters() {
        Random r = new Random(1);
        float[][] v = new float[40][32];
        for (int i = 0; i < 40; i++) {
            for (int d = 0; d < 32; d++) {
                float center = (i < 20) == (d < 16) ? 1f : 0f;
                v[i][d] = center + (float) r.nextGaussian() * 0.05f;
            }
        }
        return v;
    }

    private static double dist(float[] a, float[] b) {
        double s = 0;
        for (int d = 0; d < 3; d++) {
            s += (a[d] - b[d]) * (a[d] - b[d]);
        }
        return Math.sqrt(s);
    }

    @Test
    void keepsClustersApartWithinUnitCube() {
        float[][] p = VectorProjection.project(clusters());

        assertThat(p).hasNumberOfRows(40);
        for (float[] c : p) {
            assertThat(c).hasSize(3);
            for (float x : c) {
                assertThat(x).isBetween(-1.0001f, 1.0001f);
            }
        }
        double intra = 0;
        double inter = 0;
        int ni = 0;
        int nx = 0;
        for (int i = 0; i < 40; i++) {
            for (int j = i + 1; j < 40; j++) {
                if ((i < 20) == (j < 20)) {
                    intra += dist(p[i], p[j]);
                    ni++;
                } else {
                    inter += dist(p[i], p[j]);
                    nx++;
                }
            }
        }
        assertThat(inter / nx).isGreaterThan(2 * (intra / ni));
        // 固定種子：再算一次相同
        assertThat(VectorProjection.project(clusters())[0]).containsExactly(p[0]);
    }

    @Test
    void fewPointsOnCircle() {
        float[][] p = VectorProjection.project(new float[][] {{1, 0}, {0, 1}, {1, 1}});
        assertThat(p).hasNumberOfRows(3);
        assertThat(p[0][0]).isEqualTo(1f);
        assertThat(VectorProjection.project(new float[0][0])).isEmpty();
    }
}
