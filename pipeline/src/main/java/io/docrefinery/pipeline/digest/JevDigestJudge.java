package io.docrefinery.pipeline.digest;

import io.docrefinery.llm.jev.JevAnswer;
import io.docrefinery.llm.jev.JevClient;
import io.docrefinery.llm.jev.JevQuestion;
import java.util.Map;

/**
 * 以 Jev 判斷摘要品質：同一份 state（摘要＋原文）問兩題 Noul，平行判斷。
 * 「有依據」防止 LLM 編造數字；「涵蓋」防止漏掉主要結論。
 */
public class JevDigestJudge implements DocumentDigester.Judge {

    /** 題目版本：題目文字一改就遞增，結果快取的舊判斷失效。 */
    public static final String QUESTIONS_VERSION = "1";

    private static final JevQuestion SUPPORTED = new JevQuestion.Noul(
            "`summary` 中的每個數字、年份與敘述，是否都能在 `source` 找到明確依據？",
            "摘要的數字與敘述都直接出自原文，數值一致",
            "摘要有原文沒有的數字或敘述、數值不符，或把推論寫成事實");
    private static final JevQuestion COVERED = new JevQuestion.Noul(
            "`summary` 是否涵蓋 `source` 的主要結論（主題、關鍵數字、主要增減或排名）？",
            "讀摘要就能知道原文的主題與主要發現",
            "漏掉原文的主要發現或關鍵數字，或只寫了次要細節");

    private final JevClient jev;
    /** 稽核用關聯 ID（例如解析結果 id），可為 null。 */
    private final String correlationId;

    public JevDigestJudge(JevClient jev, String correlationId) {
        this.jev = jev;
        this.correlationId = correlationId;
    }

    @Override
    public DocumentDigester.Quality judge(String summary, String source) {
        Map<String, JevAnswer> a = jev.ask("digest-quality", Map.of("summary", summary, "source", source),
                Map.of("supported", SUPPORTED, "covered", COVERED), correlationId);
        return new DocumentDigester.Quality(prob(a.get("supported")), prob(a.get("covered")));
    }

    private static double prob(JevAnswer a) {
        return a instanceof JevAnswer.Noul n ? n.probability() : 0;
    }
}
