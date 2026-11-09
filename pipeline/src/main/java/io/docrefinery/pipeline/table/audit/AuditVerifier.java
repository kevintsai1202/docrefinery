package io.docrefinery.pipeline.table.audit;

import io.docrefinery.pipeline.table.TableNumbers;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 稽核的 LLM 看原表確認：Jev 只看得到抽出的數字，分不出「解析錯誤」與「原表本來就加不起來」；
 * 這裡讓 LLM 看表格截圖逐格比對，回 JSON，再由程式驗證（不再呼叫 LLM）：
 * <ul>
 *   <li>PARSE_ERROR：修正的標籤必須是這筆發現裡唯一的格子、最多 3 格，修正後加總要平衡（容許誤差同 SumCheck），
 *   區域文字層有數字時建議值要出現在文字層；任一不過 → UNSURE。修正只當建議，人工按「採用修正」才改資料。</li>
 *   <li>SOURCE_AS_IS：原表本身就加不起來 → 可自動排除。</li>
 *   <li>UNSURE 或回覆壞掉 → 維持人工覆核。</li>
 * </ul>
 */
public final class AuditVerifier {

    /** 提示詞版本（快取鍵的一部分；改提示詞時遞增）。 */
    public static final String PROMPT_VERSION = "audit-verify-v2";
    /** 一次最多修正幾格（太多代表整張表都讀歪了，交給人工）。 */
    private static final int MAX_CORRECTIONS = 3;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private AuditVerifier() {
    }

    /** LLM 的結論。 */
    public enum Verdict {
        /** 抽取錯誤，有建議的正確值。 */
        PARSE_ERROR,
        /** 原表本身就加不起來。 */
        SOURCE_AS_IS,
        /** 看不清楚或驗證不過。 */
        UNSURE
    }

    /** 一筆加總不符的內容：合計格與細項格（標籤與抽出的值）。 */
    public record Detail(String totalLabel, BigDecimal total, List<Part> parts) {
        public record Part(String label, BigDecimal value) {
        }
    }

    /** 建議修正：哪一格（標籤）應該是多少。 */
    public record Correction(String label, BigDecimal value) {
    }

    /** 驗證後的結論。 */
    public record Result(Verdict verdict, String reason, List<Correction> corrections) {
        static Result unsure(String reason) {
            return new Result(Verdict.UNSURE, reason, List.of());
        }
    }

    /** 給 LLM 的提示詞（搭配表格截圖）。 */
    public static String prompt(String title, Detail d) {
        StringBuilder sb = new StringBuilder();
        sb.append("這張圖是一份統計報告裡的表格").append(title == null || title.isBlank() ? "" : "「" + title + "」")
                .append("。系統從這張表抽出的數字，合計和細項加起來對不上：\n");
        sb.append("- 合計「").append(d.totalLabel()).append("」= ").append(d.total().toPlainString()).append('\n');
        for (Detail.Part p : d.parts()) {
            sb.append("- 細項「").append(p.label()).append("」= ").append(p.value().toPlainString()).append('\n');
        }
        sb.append("""
                請逐格對照圖上的數字，判斷是哪一種情況，只輸出 JSON：
                {"verdict": "PARSE_ERROR | SOURCE_AS_IS | UNSURE", "reason": "一句中文說明", "corrections": [{"label": "格子標籤", "value": "圖上的數字"}]}
                - PARSE_ERROR：有格子抽錯了，corrections 列出抽錯的格子與圖上的正確數字（只列抽錯的，最多 3 格，label 只寫「」裡面的名稱，不要加「合計」「細項」或引號）。
                - SOURCE_AS_IS：圖上的數字本身就加不起來（例如四捨五入、原表誤植、本來就不是加總關係），corrections 給空陣列。
                - UNSURE：看不清楚或無法判斷。
                """);
        return sb.toString();
    }

    /**
     * 解析並驗證 LLM 回覆。
     *
     * @param regionLines 表格範圍的文字層（逐行；沒有文字層為空清單）
     */
    public static Result evaluate(String output, Detail d, List<String> regionLines) {
        JsonNode node;
        try {
            node = JSON.readTree(clean(output));
        } catch (RuntimeException e) {
            return Result.unsure("模型回覆無法解析");
        }
        if (node == null || !node.isObject()) {
            return Result.unsure("模型回覆無法解析");
        }
        String reason = node.path("reason").asString("");
        Verdict verdict;
        try {
            verdict = Verdict.valueOf(node.path("verdict").asString(""));
        } catch (IllegalArgumentException e) {
            return Result.unsure("模型回覆的結論無法辨識");
        }
        if (verdict == Verdict.SOURCE_AS_IS) {
            return new Result(verdict, reason, List.of());
        }
        if (verdict == Verdict.UNSURE) {
            return Result.unsure(reason.isBlank() ? "模型看不清楚" : reason);
        }
        // PARSE_ERROR：驗證修正
        List<Correction> fixes = new ArrayList<>();
        for (JsonNode c : node.path("corrections")) {
            BigDecimal v = TableNumbers.parse(c.path("value").asString(""));
            if (v == null) {
                return Result.unsure("建議值不是數字：" + c.path("value").asString(""));
            }
            fixes.add(new Correction(bareLabel(c.path("label").asString("")), v));
        }
        if (fixes.isEmpty() || fixes.size() > MAX_CORRECTIONS) {
            return Result.unsure("建議修正的格數不合理（" + fixes.size() + " 格）");
        }
        Map<String, Long> counts = new java.util.HashMap<>();
        counts.merge(d.totalLabel(), 1L, Long::sum);
        d.parts().forEach(p -> counts.merge(p.label(), 1L, Long::sum));
        // 標籤是階層路徑（「加班 > 超過限額」）時，模型常只寫最後一段：唯一對得上就換成完整標籤
        List<Correction> resolved = new ArrayList<>();
        for (Correction f : fixes) {
            String label = f.label();
            if (counts.getOrDefault(label, 0L) != 1L) {
                List<String> tail = counts.keySet().stream()
                        .filter(k -> k.substring(k.lastIndexOf('>') + 1).strip().equals(f.label())).toList();
                if (tail.size() != 1 || counts.get(tail.getFirst()) != 1L) {
                    return Result.unsure("建議修正的格子「" + f.label() + "」不在這筆加總裡（或標籤重複）");
                }
                label = tail.getFirst();
            }
            resolved.add(new Correction(label, f.value()));
        }
        fixes.clear();
        fixes.addAll(resolved);
        // 套用修正後重算
        BigDecimal total = fixed(d.totalLabel(), d.total(), fixes);
        List<BigDecimal> parts = d.parts().stream().map(p -> fixed(p.label(), p.value(), fixes)).toList();
        if (!SumCheck.balances(total, parts)) {
            return Result.unsure("依建議修正後加總仍不符");
        }
        // 文字層有數字時，建議值要出現在文字層（避免模型編數字）
        String region = TableNumbers.halfWidth(String.join(" ", regionLines)).replaceAll("[,\\s]", "");
        if (region.matches(".*\\d.*")) {
            for (Correction f : fixes) {
                if (!region.contains(f.value().toPlainString())) {
                    return Result.unsure("建議值 " + f.value().toPlainString() + " 不在表格的文字層裡");
                }
            }
        }
        return new Result(Verdict.PARSE_ERROR, reason, List.copyOf(fixes));
    }

    /**
     * 去掉模型照抄提示詞的包裝：「合計「X」」「細項「X」」→ X（2026-11-10 線上實測模型會這樣回）。
     */
    static String bareLabel(String label) {
        String s = label.strip().replaceFirst("^(合計|細項)\\s*", "");
        if (s.startsWith("「") && s.endsWith("」")) {
            s = s.substring(1, s.length() - 1);
        }
        return s.strip();
    }

    /** 該格有修正就用修正值。 */
    private static BigDecimal fixed(String label, BigDecimal value, List<Correction> fixes) {
        return fixes.stream().filter(f -> f.label().equals(label)).map(Correction::value).findFirst().orElse(value);
    }

    /** 去掉程式碼框等包裝，只留 JSON。 */
    static String clean(String out) {
        if (out == null) {
            return "";
        }
        String s = out.strip().replaceAll("^```[a-zA-Z]*\\s*", "").replaceAll("\\s*```$", "").strip();
        int a = s.indexOf('{');
        int b = s.lastIndexOf('}');
        return a >= 0 && b > a ? s.substring(a, b + 1) : s;
    }
}
