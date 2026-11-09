package io.docrefinery.api.agent;

import io.docrefinery.llm.jev.JevAnswer;
import io.docrefinery.llm.jev.JevClient;
import io.docrefinery.llm.jev.JevQuestion;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.IntFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 查詢回答的「依據」判斷：把回答拆成一條條主張（句子、表格列），每條只拿它引用的資料問 Jev 一次，
 * 依據分數取平均。
 *
 * <p>為什麼逐條：整份回答對整份資料（約 1.5 萬字、含表格統計 JSON）只問一次時，Jev 分數變異很大，
 * 同一份資料兩次可以是 0.30 與 0.11（2026-11-09 實測），比改題目帶來的差異還大；拆小後每題的資料少、
 * 主張單一，結果穩定，也能指出是哪一句沒依據。
 *
 * <p>和文件摘要的判斷（JevDigestJudge）分開：查詢常是比較題，回答會寫出由資料數字直接算出的差額、百分點，
 * 或說明「資料中沒有」，這些算有依據；摘要則要求照抄原文。
 */
public final class AnswerSupport {

    /** 沒有引用編號的主張，拿來比對的整份資料字元上限。 */
    public static final int MAX_SOURCE = 30_000;
    /** 最多判斷幾條（太長的回答取前面這些）。 */
    private static final int MAX_CLAIMS = 24;
    /** 引用編號〔n〕。 */
    private static final Pattern CITE = Pattern.compile("〔(\\d+)〕");
    /** 句尾（保留標點）。 */
    private static final Pattern SENTENCE = Pattern.compile("[^。！？]+[。！？]?");
    /** 表格分隔列（| --- | :--: |）。 */
    private static final Pattern TABLE_RULE = Pattern.compile("^\\|?\\s*:?-{2,}.*$");

    private static final JevQuestion SUPPORTED = new JevQuestion.Noul(
            "`claim` 中的數字、年份與事實，是否都出自 `source`？",
            "數字與事實都能在資料中找到；由資料數字直接算出的差額、百分點、倍數或增減方向，"
                    + "以及說明「資料中沒有」某項內容，也都算有依據",
            "有資料中找不到、也無法由資料數字直接算出的數字，數值與資料不符，或把推測寫成事實");

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(AnswerSupport.class);

    private AnswerSupport() {
    }

    /**
     * 一條要判斷的主張。
     *
     * @param text  主張文字（句子或表格一列，去掉列首尾的 |）
     * @param cited 引用的資料編號；空集合＝沒有引用，拿整份資料比對
     */
    public record Claim(String text, Set<Integer> cited) {
    }

    /**
     * 回答拆成主張：段落依句號、驚嘆號、問號拆句，表格每一列一條。
     * 不判斷的：依據不足的前綴、表頭與分隔列、沒有數字也沒有引用的句子（標題、轉折語）、沒有引用的「資料中沒有」說明。
     */
    public static List<Claim> claims(String answer) {
        List<Claim> out = new ArrayList<>();
        String[] lines = (answer == null ? "" : answer).split("\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].strip();
            if (line.isEmpty() || line.startsWith("（依據不足")) {
                continue;
            }
            if (line.startsWith("|")) {
                boolean header = i + 1 < lines.length && TABLE_RULE.matcher(lines[i + 1].strip()).matches();
                if (!header && !TABLE_RULE.matcher(line).matches()) {
                    add(out, line.replaceAll("^\\|\\s*|\\s*\\|$", ""));
                }
                continue;
            }
            line = line.replaceFirst("^([*\\-•]|\\d+[.、])\\s+", "");
            Matcher m = SENTENCE.matcher(line);
            while (m.find()) {
                add(out, m.group().strip());
            }
        }
        return out.size() > MAX_CLAIMS ? out.subList(0, MAX_CLAIMS) : out;
    }

    /** 收一條主張（套用不判斷的規則）。 */
    private static void add(List<Claim> out, String text) {
        Set<Integer> cited = new LinkedHashSet<>();
        Matcher m = CITE.matcher(text);
        while (m.find()) {
            cited.add(Integer.parseInt(m.group(1)));
        }
        boolean hasDigit = text.chars().anyMatch(Character::isDigit);
        if (text.isEmpty() || (cited.isEmpty() && (!hasDigit || text.contains("資料中沒有")))) {
            return;
        }
        out.add(new Claim(text, Set.copyOf(cited)));
    }

    /**
     * 判斷回答的依據程度（各主張機率的平均，0～1）；沒有可判斷的主張、或 Jev 都失敗／沒回 Noul 時為 null（不顯示警告）。
     * 個別主張判斷失敗只記 warn 並略過。
     *
     * @param sourceOf      資料編號 → 內容（編號不存在回 null）
     * @param fullSource    整份資料（沒有引用的主張用）
     * @param correlationId 稽核用關聯 ID（例如查詢 run id），可為 null
     */
    public static Double judge(JevClient jev, String answer, IntFunction<String> sourceOf, String fullSource,
                               String correlationId) {
        List<Claim> claims = claims(answer);
        if (claims.isEmpty()) {
            return null;
        }
        String full = fullSource.length() > MAX_SOURCE ? fullSource.substring(0, MAX_SOURCE) : fullSource;
        List<Double> probs = new ArrayList<>();
        // 每條主張各問一次，平行送出（Jev 官方限速 1200 rpm）
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Double>> futures = new ArrayList<>();
            for (Claim c : claims) {
                String src = sourceFor(c, sourceOf, full);
                futures.add(pool.submit(() -> {
                    Map<String, JevAnswer> a = jev.ask("query-support", Map.of("claim", c.text(), "source", src),
                            Map.of("supported", SUPPORTED), correlationId);
                    return a.get("supported") instanceof JevAnswer.Noul n ? n.probability() : null;
                }));
            }
            for (Future<Double> f : futures) {
                try {
                    Double p = f.get();
                    if (p != null) {
                        probs.add(p);
                    }
                } catch (java.util.concurrent.ExecutionException e) {
                    // 依據只是品質提醒，不能讓一次 Jev 失敗拖垮整個查詢：略過這句，其他照算
                    LOG.warn("依據判斷有一句失敗，略過：{}", e.getCause().getMessage());
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
        return probs.isEmpty() ? null : probs.stream().mapToDouble(Double::doubleValue).average().orElse(0);
    }

    /** 主張要比對的資料：引用的編號內容；沒有引用或編號都不存在時用整份資料。 */
    private static String sourceFor(Claim c, IntFunction<String> sourceOf, String full) {
        StringBuilder sb = new StringBuilder();
        for (int n : c.cited()) {
            String s = sourceOf.apply(n);
            if (s != null) {
                sb.append("〔").append(n).append("〕").append(s).append("\n\n");
            }
        }
        return sb.isEmpty() ? full : sb.toString();
    }
}
