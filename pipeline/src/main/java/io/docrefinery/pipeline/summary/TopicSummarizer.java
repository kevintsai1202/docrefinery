package io.docrefinery.pipeline.summary;

import io.docrefinery.llm.audit.AiCallException;
import io.docrefinery.llm.audit.AiCallRecord;
import io.docrefinery.llm.audit.CorrelationIds;
import io.docrefinery.llm.chat.LlmGateway;
import io.docrefinery.llm.chat.ModelRole;
import io.docrefinery.llm.jev.JevAnswer;
import io.docrefinery.llm.jev.JevClient;
import io.docrefinery.llm.jev.JevQuestion;
import io.docrefinery.storage.summary.SummaryInput;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * 報告×議題摘要（GraphRAG 規劃第六節、9.1 ⑤⑥）：只摘要歸到該議題的切塊，避免整份資料餵給模型而失真。
 *
 * <ul>
 *   <li>切塊以 C1、C2… 編號，模型以編號引用來源；引用不存在的編號會被剔除，沒有有效來源的重點整點剔除（引用白名單）。</li>
 *   <li>輸入超過 maxInputChars：依序分組各自摘要（SUMMARY），再把各組重點連同引用合成（SYNTHESIS）。</li>
 *   <li>有 Jev 時，每個重點以 Noul 檢查「是否由所引來源支持」；低於門檻的標記待審，不刪除。</li>
 * </ul>
 * 摘要是導覽用，數字以來源切塊原文為準。
 */
public class TopicSummarizer {

    private final LlmGateway gateway;
    /** 可為 null（不做支持檢查）。 */
    private final JevClient jev;
    private final SummaryOptions options;

    public TopicSummarizer(LlmGateway gateway, JevClient jev, SummaryOptions options) {
        this.gateway = gateway;
        this.jev = jev;
        this.options = options;
    }

    /** LLM 結構化輸出。 */
    public record Points(List<RawPoint> points) {
    }

    /**
     * 模型產生的重點。
     *
     * @param text    重點（繁體中文、一句）
     * @param sources 來源切塊編號（"3" 或 "C3"）。用字串而非整數：Muse 的 strict JSON schema 不接受
     *                Spring AI 為整數產生的 format int32（2026-11-07 實測 400）
     */
    public record RawPoint(String text, List<String> sources) {
    }

    /**
     * 摘要一個議題。
     *
     * @param chunks 歸到此議題、要納入摘要的切塊（依順序）
     */
    public TopicSummaryResult summarize(UUID documentId, String topic, List<SummaryInput> chunks) {
        return summarize(documentId, topic, chunks, options);
    }

    /** 摘要一個議題（選項由呼叫端依專案設定傳入）。 */
    public TopicSummaryResult summarize(UUID documentId, String topic, List<SummaryInput> chunks,
            SummaryOptions options) {
        return new Run(options).summarize(documentId, topic, chunks);
    }

    /** 一次摘要（固定一組選項）。 */
    private final class Run {
        private final SummaryOptions options;

        Run(SummaryOptions options) {
            this.options = options;
        }

    TopicSummaryResult summarize(UUID documentId, String topic, List<SummaryInput> chunks) {
        List<UUID> ids = chunks.stream().map(SummaryInput::chunkId).toList();
        if (chunks.isEmpty()) {
            return new TopicSummaryResult(topic, List.of(), ids);
        }
        String correlationId = CorrelationIds.document(documentId);
        List<RawPoint> raw;
        if (totalChars(chunks) <= options.maxInputChars()) {
            raw = map(topic, chunks, 0, correlationId);
        } else {
            List<String> groupPoints = new ArrayList<>();
            int start = 0;
            for (List<SummaryInput> group : groups(chunks)) {
                for (RawPoint p : map(topic, group, start, correlationId)) {
                    groupPoints.add("- " + p.text() + " " + refs(p.sources()));
                }
                start += group.size();
            }
            raw = reduce(topic, groupPoints, correlationId);
        }
        List<SummaryPoint> points = validate(raw, chunks);
        return new TopicSummaryResult(topic, check(points, chunks, correlationId), ids);
    }


    /** 摘要一組切塊；編號從 offset+1 起（全文件統一編號，合成時才能引用）。 */
    private List<RawPoint> map(String topic, List<SummaryInput> group, int offset, String correlationId) {
        StringBuilder prompt = new StringBuilder()
                .append("以下是一份報告中歸類為「").append(topic).append("」議題的段落，每段以 [C編號] 標示。\n")
                .append("請整理這個議題的重點，最多 ").append(options.maxPoints()).append(" 點。要求：\n")
                .append("- 每點一句繁體中文（台灣用語），只寫段落中明確出現的內容，不推論、不補充。\n")
                .append("- 數字照原文寫，含單位與年月。\n")
                .append("- sources 填支持該重點的段落編號（例如 C3 填 \"3\"），至少一個。\n\n");
        for (int i = 0; i < group.size(); i++) {
            SummaryInput c = group.get(i);
            prompt.append("[C").append(offset + i + 1).append("]");
            if (!c.headingPath().isEmpty()) {
                prompt.append("（").append(String.join(" > ", c.headingPath())).append("）");
            }
            prompt.append('\n').append(truncate(c.content(), options.maxInputChars())).append("\n\n");
        }
        Points p = gateway.structured(ModelRole.SUMMARY, "summary-map", prompt.toString(), Points.class, correlationId);
        return p == null || p.points() == null ? List.of() : p.points();
    }

    /** 合成各組重點（保留引用編號）。 */
    private List<RawPoint> reduce(String topic, List<String> groupPoints, String correlationId) {
        String prompt = "以下是同一份報告「" + topic + "」議題分段整理的重點，括號內是來源段落編號。\n"
                + "請合併成最多 " + options.maxPoints() + " 點的議題摘要：去除重複、保留重要數字（照原文），"
                + "每點一句繁體中文；sources 沿用原重點的段落編號（只填數字），不得新增編號。\n\n"
                + String.join("\n", groupPoints);
        Points p = gateway.structured(ModelRole.SYNTHESIS, "summary-reduce", prompt, Points.class, correlationId);
        return p == null || p.points() == null ? List.of() : p.points();
    }

    /** 引用白名單：只保留存在的編號；沒有有效來源或空白的重點剔除；限制點數。 */
    private List<SummaryPoint> validate(List<RawPoint> raw, List<SummaryInput> chunks) {
        List<SummaryPoint> out = new ArrayList<>();
        for (RawPoint p : raw) {
            if (p == null || p.text() == null || p.text().isBlank() || p.sources() == null) {
                continue;
            }
            Set<Integer> valid = new LinkedHashSet<>();
            for (String ref : p.sources()) {
                Integer n = refNumber(ref);
                if (n != null && n >= 1 && n <= chunks.size()) {
                    valid.add(n);
                }
            }
            if (valid.isEmpty()) {
                continue;
            }
            List<SummaryPoint.Source> sources = valid.stream().map(n -> chunks.get(n - 1))
                    .map(c -> new SummaryPoint.Source(c.chunkId(), c.ordinal(), c.pageFrom())).toList();
            out.add(new SummaryPoint(p.text().strip(), sources, null, false));
            if (out.size() == options.maxPoints()) {
                break;
            }
        }
        return out;
    }

    /** 支持檢查：每個重點一題 Noul（平行送出），低於門檻標記待審。沒有 Jev 原樣回傳。 */
    private List<SummaryPoint> check(List<SummaryPoint> points, List<SummaryInput> chunks, String correlationId) {
        if (jev == null || points.isEmpty()) {
            return points;
        }
        Map<UUID, SummaryInput> byId = new LinkedHashMap<>();
        chunks.forEach(c -> byId.put(c.chunkId(), c));
        JevQuestion question = new JevQuestion.Noul(
                "`sources` 的內容是否明確支持 `point` 這句敘述（包含其中的數字）？",
                "來源段落直接寫出這句敘述的內容，數字一致",
                "來源段落沒有提到、數字不符，或敘述是推論出來的");
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<SummaryPoint>> futures = new ArrayList<>();
            for (SummaryPoint p : points) {
                futures.add(pool.submit(() -> {
                    String sources = String.join("\n---\n", p.sources().stream()
                            .map(s -> truncate(byId.get(s.chunkId()).content(), options.maxSourceCharsSupport())).toList());
                    Map<String, JevAnswer> a = jev.ask("summary-support", Map.of("point", p.text(), "sources", sources),
                            Map.of("supported", question), correlationId);
                    double prob = a.get("supported") instanceof JevAnswer.Noul n ? n.probability() : 0;
                    return new SummaryPoint(p.text(), p.sources(), prob, prob < options.supportThreshold());
                }));
            }
            List<SummaryPoint> out = new ArrayList<>();
            for (Future<SummaryPoint> f : futures) {
                out.add(f.get());
            }
            return out;
        } catch (ExecutionException e) {
            throw e.getCause() instanceof AiCallException a ? a
                    : new AiCallException("摘要支持檢查失敗：" + e.getCause().getMessage(), e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AiCallException("摘要支持檢查被中斷", e);
        }
    }

    /** 依序分組，每組累計不超過 maxInputChars（單一切塊過長時自成一組並截斷）。 */
    private List<List<SummaryInput>> groups(List<SummaryInput> chunks) {
        List<List<SummaryInput>> groups = new ArrayList<>();
        List<SummaryInput> cur = new ArrayList<>();
        int size = 0;
        for (SummaryInput c : chunks) {
            int len = Math.min(c.content().length(), options.maxInputChars());
            if (!cur.isEmpty() && size + len > options.maxInputChars()) {
                groups.add(cur);
                cur = new ArrayList<>();
                size = 0;
            }
            cur.add(c);
            size += len;
        }
        if (!cur.isEmpty()) {
            groups.add(cur);
        }
        return groups;
    }

    }

    /** 輸入指紋：切塊 id 排序後的 SHA-256（輸入沒變就不重做）。 */
    public static String fingerprint(List<UUID> chunkIds) {
        return AiCallRecord.sha256(String.join(",", chunkIds.stream().map(UUID::toString).sorted().toList()));
    }

    private static int totalChars(List<SummaryInput> chunks) {
        return chunks.stream().mapToInt(c -> c.content().length()).sum();
    }

    private static String refs(List<String> sources) {
        return sources == null ? "" : "(" + String.join(",", sources.stream().map(TopicSummarizer::refNumber)
                .filter(n -> n != null).map(n -> "[C" + n + "]").toList()) + ")";
    }

    /** "3"、"C3"、"[C3]" → 3；無法解析回 null。 */
    static Integer refNumber(String ref) {
        if (ref == null) {
            return null;
        }
        String digits = ref.replaceAll("[^0-9]", "");
        return digits.isEmpty() || digits.length() > 6 ? null : Integer.valueOf(digits);
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
