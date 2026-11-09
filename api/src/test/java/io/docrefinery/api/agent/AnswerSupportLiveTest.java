package io.docrefinery.api.agent;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.llm.audit.AuditSettings;
import io.docrefinery.llm.jev.JevClient;
import io.docrefinery.llm.jev.JevSettings;
import io.docrefinery.llm.audit.Maskers;
import io.docrefinery.llm.audit.RetryPolicy;
import io.docrefinery.pipeline.digest.JevDigestJudge;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 查詢依據判斷的實測：線上一次比較題的回答（數字照抄資料、另有差額與「資料中沒有」說明）
 * 逐句判斷應穩定判為有依據（3 次都 ≥ 0.7）；把數字改掉並加一句編造結論的回答分數要明顯較低。
 * 資料：src/test/resources/support/satisfaction.json（2026-11-09 自線上示範專案取出）。
 */
class AnswerSupportLiveTest {

    @Test
    @EnabledIfEnvironmentVariable(named = "TYPESAFE_API_KEY", matches = ".+")
    void 比較題回答有依據竄改數字則無() throws Exception {
        JsonNode fx;
        try (InputStream in = getClass().getResourceAsStream("/support/satisfaction.json")) {
            fx = JsonMapper.builder().build().readTree(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
        String answer = fx.get("answer").asString();
        String source = fx.get("source").asString();
        // 竄改：把 113 年很滿意 29.1% 改成 39.1%，並加一句資料沒有的結論
        String tampered = answer.replace("29.1%", "39.1%") + "\n主因是 113 年基本工資大幅調升。";
        JevClient jev = new JevClient(RestClient.create(), new JevSettings("https://api.typesafe.ai",
                System.getenv("TYPESAFE_API_KEY"), "jev-1.14.0", 4), r -> { }, Maskers.taiwanNationalId(),
                new AuditSettings("live-test", false), RetryPolicy.of(3, Duration.ofSeconds(1)));

        // 測試資料的來源是「〔n〕標籤＼n內容」串接，拆回編號 → 內容
        Map<Integer, String> byNo = new HashMap<>();
        Matcher m = Pattern.compile("〔(\\d+)〕([^〔]*)").matcher(source);
        while (m.find()) {
            byNo.merge(Integer.parseInt(m.group(1)), m.group(2), String::concat);
        }

        // Jev 有隨機性：各跑 3 次看範圍
        for (int i = 0; i < 3; i++) {
            double oldScore = new JevDigestJudge(jev, null).judge(answer, source).support();
            Double real = AnswerSupport.judge(jev, answer, byNo::get, source, null);
            Double fake = AnswerSupport.judge(jev, tampered, byNo::get, source, null);
            System.out.printf("第 %d 次：舊（整份一次）=%.3f 新（逐句）：原回答=%.3f 竄改=%.3f%n", i + 1, oldScore, real, fake);
            assertThat(real).isGreaterThanOrEqualTo(0.7);
            assertThat(fake).isLessThan(real - 0.1);
        }
    }
}
