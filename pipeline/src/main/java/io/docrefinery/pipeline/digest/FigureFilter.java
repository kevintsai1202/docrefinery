package io.docrefinery.pipeline.digest;

import io.docrefinery.llm.jev.JevAnswer;
import io.docrefinery.llm.jev.JevClient;
import io.docrefinery.llm.jev.JevQuestion;
import io.docrefinery.storage.ai.AiResultCacheStore;
import io.docrefinery.storage.chunk.ChunkDigestStore.DigestChunk;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.ToDoubleFunction;
import javax.imageio.ImageIO;

/**
 * 摘要前篩選圖片切塊：只留含關鍵數據或結論的圖（統計圖的數值、比例），去掉工程圖、流程圖、圖示、條碼、QR 碼等雜訊。
 *
 * <ul>
 *   <li>先以 Jev 判斷圖片切塊的「文字」（圖說、圖片類型、圖內 OCR 文字）。2026-11-08 實測 130 張：統計圖 0.96～0.97，
 *       工程圖、流程圖、條碼、QR 碼 0.02～0.07（含本地分類誤標為長條圖的專利工程圖）。</li>
 *   <li>文字判斷落在不確定區間時，才把圖片送給 Jev 再判斷（使用者 2026-11-08 核可的出境例外，設定可關）。
 *       實測 81 張：看圖與只看文字的判斷全部一致，唯一改善是 OCR 沒讀到數值、只有圖名的統計圖（0.56 → 0.98）。</li>
 * </ul>
 */
public final class FigureFilter {

    /** 題目版本：題目文字一改就遞增，結果快取的舊判斷失效。 */
    public static final String QUESTION_VERSION = "1";

    private static final String QUESTION = "這張圖是否含有能幫助理解文件內容的關鍵數據或結論（例如統計圖的數值、比例、排名、趨勢），值得寫進文件摘要？";
    private static final String YES = "圖內有具體數值、比例或可讀出的結論（例如各組百分比、趨勢），讀者需要它才能完整理解內容";
    private static final String NO = "只是示意圖、工程圖、流程圖、照片、圖示、條碼或 QR 碼，或只有元件編號、看不出數據";

    static final JevQuestion INFORMATIVE = new JevQuestion.Noul(
            "`figure` 是一張圖片的文字描述（圖說、圖片類型、圖內辨識出的文字）。" + QUESTION, YES, NO);
    static final JevQuestion INFORMATIVE_VISUAL = new JevQuestion.Noul(
            "看圖片 `image`，並參考它的文字描述 `figure`（圖說、圖片類型、圖內辨識文字）。" + QUESTION, YES, NO);

    /**
     * 篩選選項。
     *
     * @param threshold 放進摘要的機率門檻
     * @param low       文字判斷不確定區間下限（含）：落在 [low, high) 時改看圖
     * @param high      不確定區間上限（不含）
     */
    public record Options(double threshold, double low, double high) {
    }

    private FigureFilter() {
    }

    /** 以 Jev 判斷一張圖片切塊（文字）值得放進摘要的機率。 */
    public static ToDoubleFunction<String> jev(JevClient jev, String correlationId) {
        return content -> jev.ask("figure-informative", Map.of("figure", content), Map.of("informative", INFORMATIVE),
                correlationId).get("informative") instanceof JevAnswer.Noul n ? n.probability() : 0;
    }

    /**
     * 看圖判斷（圖片出境）：找不到圖檔或尺寸無法符合 Jev 限制時回傳 NaN（沿用文字判斷）。
     *
     * @param image 圖片切塊 → 原始圖檔（找不到為 empty）
     * @param cache 結果快取（可為 null）；鍵含圖檔雜湊
     */
    public static Function<DigestChunk, Double> jevVisual(JevClient jev, String correlationId,
            Function<DigestChunk, Optional<byte[]>> image, CachedDigestCalls.Cache cache, String model) {
        return chunk -> {
            byte[] png = image.apply(chunk).map(FigureFilter::fitForJev).orElse(null);
            if (png == null) {
                return Double.NaN;
            }
            String key = AiResultCacheStore.key("jev", model, "figure-informative-visual", QUESTION_VERSION,
                    chunk.content(), io.docrefinery.llm.audit.AiCallRecord.sha256Bytes(png));
            if (cache != null) {
                Optional<String> hit = cache.get(key);
                if (hit.isPresent()) {
                    return Double.parseDouble(hit.get());
                }
            }
            String ref = UUID.randomUUID().toString();
            double p = jev.askWithImages("figure-informative-visual", Map.of("image", ref, "figure", chunk.content()),
                    Map.of(ref, png), Map.of("informative", INFORMATIVE_VISUAL), correlationId)
                    .get("informative") instanceof JevAnswer.Noul n ? n.probability() : Double.NaN;
            if (cache != null && !Double.isNaN(p)) {
                cache.put(key, "jev", model, "figure-informative-visual", String.format(Locale.ROOT, "%s", p));
            }
            return p;
        };
    }

    /** 只看文字（不看圖）。 */
    public static List<DigestChunk> apply(List<DigestChunk> chunks, ToDoubleFunction<String> judge, double threshold) {
        return apply(chunks, judge, null, new Options(threshold, 1, 1));
    }

    /**
     * 去掉不值得放進摘要的圖片切塊（其他切塊不變）。
     *
     * @param text   圖片切塊文字 → 機率
     * @param visual 看圖判斷（可為 null＝不看圖）；回傳 NaN 表示看不到圖
     */
    public static List<DigestChunk> apply(List<DigestChunk> chunks, ToDoubleFunction<String> text,
            Function<DigestChunk, Double> visual, Options options) {
        List<DigestChunk> out = new ArrayList<>(chunks.size());
        for (DigestChunk c : chunks) {
            if (!"IMAGE".equals(c.kind())) {
                out.add(c);
                continue;
            }
            double p = text.applyAsDouble(c.content());
            if (visual != null && p >= options.low() && p < options.high()) {
                Double v = visual.apply(c);
                if (v != null && !v.isNaN()) {
                    p = v;
                }
            }
            if (p >= options.threshold()) {
                out.add(c);
            }
        }
        return out;
    }

    /**
     * 縮放到 Jev 的圖片限制，輸出 PNG：每邊不超過 1024 px，短邊至少 320 px（實測短邊 256 會被拒），總像素 ≥ 78,400。
     * 比例太極端（例如細長條碼）無法同時滿足時回傳 null。
     */
    public static byte[] fitForJev(byte[] raw) {
        try {
            BufferedImage src = ImageIO.read(new ByteArrayInputStream(raw));
            if (src == null) {
                return null;
            }
            double w = src.getWidth();
            double h = src.getHeight();
            double scale = Math.min(1.0, Math.min(1024 / w, 1024 / h));
            if (Math.min(w, h) * scale < 320) {
                scale = 320 / Math.min(w, h);
            }
            int nw = (int) Math.round(w * scale);
            int nh = (int) Math.round(h * scale);
            if (nw > 1568 || nh > 1568 || nw < 320 || nh < 320 || (long) nw * nh < 78_400) {
                return null;
            }
            BufferedImage out = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = out.createGraphics();
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, nw, nh);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.drawImage(src, 0, 0, nw, nh, null);
            g.dispose();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            ImageIO.write(out, "png", bos);
            return bos.toByteArray();
        } catch (IOException e) {
            return null;
        }
    }
}
