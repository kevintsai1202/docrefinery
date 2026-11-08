package io.docrefinery.pipeline.digest;

import io.docrefinery.llm.jev.JevAnswer;
import io.docrefinery.llm.jev.JevClient;
import io.docrefinery.llm.jev.JevQuestion;
import io.docrefinery.storage.chunk.ChunkDigestStore.DigestChunk;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.ToDoubleFunction;

/**
 * 摘要前篩選圖片切塊：只留含關鍵數據或結論的圖（統計圖的數值、比例），去掉工程圖、流程圖、圖示、條碼、QR 碼等雜訊。
 * 以 Jev 判斷圖片切塊的「文字」（圖說、圖片類型、圖內 OCR 文字）；圖片本身不出境。
 * 2026-11-08 實測 130 張：統計圖 0.96～0.97，工程圖、流程圖、條碼、QR 碼 0.02～0.07（含本地分類誤標為長條圖的工程圖）。
 */
public final class FigureFilter {

    /** 題目版本：題目文字一改就遞增，結果快取的舊判斷失效。 */
    public static final String QUESTION_VERSION = "1";

    static final JevQuestion INFORMATIVE = new JevQuestion.Noul(
            "`figure` 是一張圖片的文字描述（圖說、圖片類型、圖內辨識出的文字）。這張圖是否含有能幫助理解文件內容的關鍵數據或結論"
                    + "（例如統計圖的數值、比例、排名、趨勢），值得寫進文件摘要？",
            "圖內有具體數值、比例或可讀出的結論（例如各組百分比、趨勢），讀者需要它才能完整理解內容",
            "只是示意圖、工程圖、流程圖、照片、圖示、條碼或 QR 碼，或只有元件編號、看不出數據");

    private FigureFilter() {
    }

    /** 以 Jev 判斷一張圖片切塊值得放進摘要的機率。 */
    public static ToDoubleFunction<String> jev(JevClient jev, String correlationId) {
        return content -> jev.ask("figure-informative", Map.of("figure", content), Map.of("informative", INFORMATIVE),
                correlationId).get("informative") instanceof JevAnswer.Noul n ? n.probability() : 0;
    }

    /**
     * 去掉機率低於門檻的圖片切塊（其他切塊不變）。
     *
     * @param judge     圖片切塊文字 → 機率
     * @param threshold 門檻（設定 digest.figure-threshold）
     */
    public static List<DigestChunk> apply(List<DigestChunk> chunks, ToDoubleFunction<String> judge, double threshold) {
        List<DigestChunk> out = new ArrayList<>(chunks.size());
        for (DigestChunk c : chunks) {
            if (!"IMAGE".equals(c.kind()) || judge.applyAsDouble(c.content()) >= threshold) {
                out.add(c);
            }
        }
        return out;
    }
}
