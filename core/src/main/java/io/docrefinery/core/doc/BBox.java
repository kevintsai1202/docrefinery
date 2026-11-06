package io.docrefinery.core.doc;

/**
 * 版面框座標，統一為「左上原點、0..1 比例」，與解析引擎無關。
 *
 * <p>各引擎原始座標不同：Docling 用頁面點數且常為左下原點，MinerU content_list 用 0..1000 正規化。
 * 一律在 adapter 轉成本格式，下游（溯源、裁圖、跨引擎比對）不必知道來源引擎。
 * 若需換回點數，乘上 {@link Page} 的寬高即可。
 *
 * @param x0 左緣比例
 * @param y0 上緣比例
 * @param x1 右緣比例
 * @param y1 下緣比例
 */
public record BBox(double x0, double y0, double x1, double y1) {

    /** 原始座標的原點位置。 */
    public enum Origin { TOP_LEFT, BOTTOM_LEFT }

    /** 浮點誤差容忍值：引擎給的框常略超出頁面邊界。 */
    private static final double EPS = 1e-6;

    public BBox {
        if (x1 < x0 - EPS || y1 < y0 - EPS) {
            throw new IllegalArgumentException(
                    "bbox 右下角不可小於左上角：(%s,%s)-(%s,%s)".formatted(x0, y0, x1, y1));
        }
    }

    /**
     * 由頁面點數座標建立。
     *
     * @param left       左緣
     * @param top        上緣（依 origin 解讀）
     * @param right      右緣
     * @param bottom     下緣（依 origin 解讀）
     * @param pageWidth  頁寬（點）
     * @param pageHeight 頁高（點）
     * @param origin     原始座標原點
     */
    public static BBox fromPoints(double left, double top, double right, double bottom,
                                  double pageWidth, double pageHeight, Origin origin) {
        double yTop = origin == Origin.BOTTOM_LEFT ? pageHeight - top : top;
        double yBottom = origin == Origin.BOTTOM_LEFT ? pageHeight - bottom : bottom;
        return new BBox(
                clamp(left / pageWidth), clamp(Math.min(yTop, yBottom) / pageHeight),
                clamp(right / pageWidth), clamp(Math.max(yTop, yBottom) / pageHeight));
    }

    /** 由 0..1000 正規化座標（MinerU content_list）建立。 */
    public static BBox fromPermille(double x0, double y0, double x1, double y1) {
        return new BBox(clamp(x0 / 1000), clamp(y0 / 1000), clamp(x1 / 1000), clamp(y1 / 1000));
    }

    /** 把略超出頁面的值夾回 0..1。 */
    private static double clamp(double v) {
        return Math.max(0.0, Math.min(1.0, v));
    }
}
