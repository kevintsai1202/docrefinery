package io.docrefinery.api.retrieval;

import io.docrefinery.llm.jev.JevAnswer;
import io.docrefinery.llm.jev.JevClient;
import io.docrefinery.llm.jev.JevQuestion;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * 檢索篩選的 Jev 題目比較（RETRIEVAL_JEV_EXPERIMENT=1 時執行，實際呼叫 Jev）：同一題、相關與不相關段落，
 * 比較不同寫法的機率，挑出能分開兩者的題目。
 */
@EnabledIfEnvironmentVariable(named = "RETRIEVAL_JEV_EXPERIMENT", matches = ".+")
@SpringBootTest(properties = {"docrefinery.worker.enabled=false", "spring.task.scheduling.pool.size=1"})
class RetrievalJevLiveTest {

    @Autowired
    JevClient jev;
    @Autowired
    io.docrefinery.pipeline.retrieval.RetrievalPipeline pipeline;
    @Autowired
    org.springframework.jdbc.core.simple.JdbcClient jdbc;

    /** 用資料庫裡的真實切塊，直接比對 ask 與檢索流程送出的結果。 */
    @Test
    void realChunk() throws Exception {
        String question = "113年女性勞動參與率是多少？和10年前比較有什麼變化？";
        String content = jdbc.sql("SELECT content FROM document_chunk WHERE content LIKE '%我國女性25~39歲勞參率%' LIMIT 1")
                .query(String.class).single();
        System.out.println("JEV-REAL length=" + content.length() + " head=" + content.substring(0, Math.min(80, content.length())).replace('\n', ' '));
        Map<String, JevAnswer> a = jev.ask("retrieval-experiment", Map.of("question", question, "passage", content),
                Map.of("relevant", new JevQuestion.Noul("`passage` 是否包含回答 `question` 所需的資料（數字、事實、定義或結論）？",
                        "段落直接提供回答所需的資料，或是回答不可缺少的一部分", "段落與問題無關，或只是提到相同的詞、沒有回答所需的資料")),
                "experiment");
        System.out.println("JEV-REAL direct=" + ((JevAnswer.Noul) a.get("relevant")).probability());
        java.lang.reflect.Field f = pipeline.getClass().getDeclaredField("ports");
        f.setAccessible(true);
        io.docrefinery.pipeline.retrieval.RetrievalPipeline.Ports ports =
                (io.docrefinery.pipeline.retrieval.RetrievalPipeline.Ports) f.get(pipeline);
        System.out.println("JEV-REAL ports=" + ports.jevRelevance(question, content));
    }

    @Test
    void comparePhrasings() {
        String question = "113年女性勞動參與率是多少？和10年前比較有什麼變化？";
        String relevant = "## (三)我國女性25~39歲勞參率高於美、日、韓，惟50歲以上較低 113 年我國男、女性勞參率分別為 67.1%、"
                + "51.9%，女性較 103 年增加 1.3 個百分點。";
        String partial = "## 表1-2 勞動力參與率 欄：103年、男性 113年、增減數、女性 113年 列：總計、15~24歲、25~44歲";
        String irrelevant = "## 移工薪資 113 年產業移工平均每月總薪資 33,000 元，較上年增加 2.1%。";
        Map<String, JevQuestion> qs = new LinkedHashMap<>();
        qs.put("v1_strict", new JevQuestion.Noul("`passage` 是否包含回答 `question` 所需的資料（數字、事實、定義或結論）？",
                "段落直接提供回答所需的資料，或是回答不可缺少的一部分", "段落與問題無關，或只是提到相同的詞、沒有回答所需的資料"));
        qs.put("v2_existing", new JevQuestion.Noul("`passage` 是否包含能回答或直接支持 `query` 的資訊？",
                "段落直接回答或提供查詢所需的事實、數據", "段落與查詢無關，或只是提到相同關鍵字"));
        qs.put("v3_partial", new JevQuestion.Noul("`passage` 是否提供了有助於回答 `query` 的資訊（即使只回答其中一部分）？",
                "段落含有與查詢相關的數字、事實或說明，可用來回答查詢的全部或一部分", "段落談的是其他主題，對回答查詢沒有幫助"));
        for (String[] p : new String[][] {{"相關", relevant}, {"部分（只有表頭）", partial}, {"無關", irrelevant}}) {
            Map<String, JevAnswer> a = jev.ask("retrieval-experiment",
                    Map.of("question", question, "query", question, "passage", p[1]), qs, "experiment");
            StringBuilder sb = new StringBuilder(p[0]).append("：");
            a.forEach((k, v) -> sb.append(k).append('=').append(String.format("%.2f",
                    v instanceof JevAnswer.Noul n ? n.probability() : -1)).append("  "));
            System.out.println("JEV-EXPERIMENT " + sb);
        }
    }
}
