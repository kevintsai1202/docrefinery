package io.docrefinery.pipeline.digest;

import io.docrefinery.llm.chat.ModelRole;
import io.docrefinery.storage.chunk.ChunkDigestStore;
import io.docrefinery.storage.chunk.ChunkDigestStore.DigestChunk;
import io.docrefinery.storage.chunk.ChunkDigestStore.DigestRow;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;

/**
 * 章節摘要與文件摘要（RAG 父子檢索的父層）：切塊依標題路徑前 N 層分章節，每章節以 LLM 摘要，
 * 再由章節摘要合成文件摘要。
 *
 * <ul>
 *   <li>章節可不連續（同一標題在後面又出現）：依標題第一次出現的順序合併。沒有標題的切塊（封面、前言）自成一節。</li>
 *   <li>原文很短的章節不呼叫 LLM，直接以原文當摘要；只有一個章節的文件，文件摘要沿用該章節。</li>
 *   <li>超過字數上限：切塊依序裝成數段各自摘要（SUMMARY），再合成（SYNTHESIS）。</li>
 * </ul>
 * 只送文字給 LLM（經 LLMGateway 遮罩與稽核）。token 為估計值（見 {@link #tokens(String)}）。
 */
public class DocumentDigester {

    /** LLM 文字呼叫（正式環境接 LlmGateway.text，測試用假的）。 */
    @FunctionalInterface
    public interface Summarize {
        String call(ModelRole role, String purpose, String prompt);
    }

    /** 文件端向量化。 */
    @FunctionalInterface
    public interface Embed {
        List<float[]> embed(List<String> texts);
    }

    /** 一個章節：標題路徑（前 N 層）與所屬切塊（依序號）。 */
    public record Section(List<String> headingPath, List<DigestChunk> chunks) {
    }

    /**
     * Jev 品質判斷結果。
     *
     * @param support  摘要的數字與敘述都有原文依據的機率
     * @param coverage 摘要涵蓋原文主要結論的機率
     */
    public record Quality(double support, double coverage) {
    }

    /** 品質判斷（正式環境接 Jev 兩題 Noul，測試用假的）。 */
    @FunctionalInterface
    public interface Judge {
        Quality judge(String summary, String source);
    }

    /** 一段摘要與其品質（未檢查時 support／coverage 為 null）。 */
    public record Result(String text, Double support, Double coverage, boolean needsReview, boolean rewritten) {
        static Result unchecked(String text) {
            return new Result(text, null, null, false, false);
        }
    }

    private final Summarize llm;
    private final Embed embed;
    /** 可為 null（不檢查品質）。 */
    private final Judge judge;
    private final DigestOptions options;
    /** 提示詞（敘述、表格、文件與領域補充）。 */
    private final DigestPrompts prompts;

    public DocumentDigester(Summarize llm, Embed embed, DigestOptions options) {
        this(llm, embed, null, options);
    }

    public DocumentDigester(Summarize llm, Embed embed, Judge judge, DigestOptions options) {
        this(llm, embed, judge, options, DigestPrompts.DEFAULT);
    }

    /** 指定提示詞（實驗或領域補充）。 */
    public DocumentDigester(Summarize llm, Embed embed, Judge judge, DigestOptions options, DigestPrompts prompts) {
        this.prompts = prompts;
        this.llm = llm;
        this.embed = embed;
        this.judge = judge;
        this.options = options;
    }

    /** 是否會做品質檢查。 */
    public boolean checksQuality() {
        return judge != null && options.qualityCheck();
    }

    /**
     * 只檢查品質（不重寫）：補檢查既有摘要用。
     *
     * @return 品質與是否待審
     */
    public Result check(String summary, String source) {
        Quality q = judge.judge(summary, truncate(source));
        return new Result(summary, q.support(), q.coverage(), !passes(q), false);
    }

    private boolean passes(Quality q) {
        return q.support() >= options.supportThreshold() && q.coverage() >= options.coverageThreshold();
    }

    /**
     * 摘要並檢查品質：不合格且允許重寫時，附上不合格原因重寫一次，取較好的一版；仍不合格標記待審。
     *
     * @param source 判斷用的原文（章節為切塊原文，文件為各章節摘要）
     */
    private Result summarizeChecked(List<String> parts, String purpose, String instruction, String source) {
        Reduced reduced = reduce(parts, purpose, instruction);
        String text = reduced.text();
        if (!checksQuality()) {
            return Result.unchecked(text);
        }
        // 分段摘要時，合成結果對照「各段摘要」判斷（原文過長，截斷後判斷會把後段內容誤判為無依據）
        String basis = reduced.partials() == null ? source : reduced.partials();
        String judged = truncate(basis);
        Quality q = judge.judge(text, judged);
        if (passes(q) || !options.rewrite()) {
            return new Result(text, q.support(), q.coverage(), !passes(q), false);
        }
        String note = "\n\n上一版摘要未通過檢查：" + (q.support() < options.supportThreshold()
                ? "有數字或敘述在原文找不到依據，請只寫原文明確寫出的內容；" : "")
                + (q.coverage() < options.coverageThreshold() ? "漏掉了原文的主要結論，請涵蓋主題、關鍵數字與主要變化；" : "");
        // 重寫只重做最後一步（分段摘要沿用）
        String second = call(ModelRole.SYNTHESIS, purpose + "-rewrite", instruction + note,
                reduced.partials() == null ? reduced.input() : reduced.partials());
        Quality q2 = judge.judge(second, judged);
        boolean secondBetter = Math.min(q2.support(), q2.coverage()) >= Math.min(q.support(), q.coverage());
        return secondBetter ? new Result(second, q2.support(), q2.coverage(), !passes(q2), true)
                : new Result(text, q.support(), q.coverage(), true, true);
    }

    private String truncate(String source) {
        return source.length() <= options.maxJudgeChars() ? source : source.substring(0, options.maxJudgeChars());
    }

    /**
     * 產生一份解析結果的摘要：第一筆為文件摘要，其後為各章節。
     *
     * @param chunks 切塊（依序號）
     */
    public List<DigestRow> digest(UUID documentId, List<DigestChunk> chunks) {
        if (chunks.isEmpty()) {
            return List.of();
        }
        List<Section> sections = group(chunks, options.sectionDepth());
        List<Result> sectionResults = summarizeSections(sections);
        List<String> sectionTexts = sectionResults.stream().map(Result::text).toList();

        Result docResult;
        if (sections.size() == 1) {
            docResult = sectionResults.get(0);
        } else {
            List<String> parts = new ArrayList<>();
            for (int i = 0; i < sections.size(); i++) {
                parts.add("【" + title(sections.get(i).headingPath()) + "】\n" + sectionTexts.get(i));
            }
            docResult = summarizeChecked(parts, "digest-document", prompts.withHint(prompts.document()),
                    String.join("\n\n", parts));
        }
        String docText = docResult.text();

        List<String> embedInputs = new ArrayList<>();
        embedInputs.add("文件摘要\n" + docText);
        for (int i = 0; i < sections.size(); i++) {
            embedInputs.add("章節：" + title(sections.get(i).headingPath()) + "\n" + sectionTexts.get(i));
        }
        List<float[]> vectors = embed.embed(embedInputs);

        List<DigestRow> rows = new ArrayList<>();
        rows.add(new DigestRow(ChunkDigestStore.DOCUMENT, -1, List.of(), chunks.stream().map(DigestChunk::id).toList(),
                chunks.stream().mapToInt(DigestChunk::pageFrom).min().orElse(1),
                chunks.stream().mapToInt(DigestChunk::pageTo).max().orElse(1), docText, tokens(docText),
                chunks.stream().mapToInt(c -> tokens(c.content())).sum(), vectors.get(0), docResult.support(),
                docResult.coverage(), docResult.needsReview(), docResult.rewritten()));
        for (int i = 0; i < sections.size(); i++) {
            Section s = sections.get(i);
            Result r = sectionResults.get(i);
            rows.add(new DigestRow(ChunkDigestStore.SECTION, i, s.headingPath(),
                    s.chunks().stream().map(DigestChunk::id).toList(),
                    s.chunks().stream().mapToInt(DigestChunk::pageFrom).min().orElse(1),
                    s.chunks().stream().mapToInt(DigestChunk::pageTo).max().orElse(1), sectionTexts.get(i),
                    tokens(sectionTexts.get(i)), s.chunks().stream().mapToInt(c -> tokens(c.content())).sum(),
                    vectors.get(i + 1), r.support(), r.coverage(), r.needsReview(), r.rewritten()));
        }
        return rows;
    }

    /** 依標題路徑前 depth 層分章節（第一次出現的順序）。 */
    static List<Section> group(List<DigestChunk> chunks, int depth) {
        Map<List<String>, List<DigestChunk>> map = new LinkedHashMap<>();
        for (DigestChunk c : chunks) {
            List<String> key = List.copyOf(c.headingPath().subList(0, Math.min(depth, c.headingPath().size())));
            map.computeIfAbsent(key, k -> new ArrayList<>()).add(c);
        }
        return map.entrySet().stream().map(e -> new Section(e.getKey(), e.getValue())).toList();
    }

    /** 各章節摘要（同時最多 concurrency 個；任一失敗整份失敗）。 */
    private List<Result> summarizeSections(List<Section> sections) {
        Semaphore permits = new Semaphore(options.concurrency());
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Result>> futures = new ArrayList<>();
            for (Section s : sections) {
                futures.add(pool.submit(() -> {
                    permits.acquire();
                    try {
                        return summarizeSection(s);
                    } finally {
                        permits.release();
                    }
                }));
            }
            List<Result> out = new ArrayList<>();
            for (Future<Result> f : futures) {
                out.add(f.get());
            }
            return out;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("章節摘要被中斷", e);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException re) {
                throw re;
            }
            throw new IllegalStateException(e.getCause());
        }
    }

    /** 一個章節：短的直接用原文，否則摘要（過長先分段）。 */
    private Result summarizeSection(Section s) {
        String source = String.join("\n\n", s.chunks().stream().map(DigestChunk::content).toList()).strip();
        if (source.length() <= options.minSourceChars()) {
            // 原文即摘要：不需檢查，記為滿分
            return checksQuality() ? new Result(source, 1.0, 1.0, false, false) : Result.unchecked(source);
        }
        List<String> parts = s.chunks().stream().map(DigestChunk::content).toList();
        String heading = "章節：" + title(s.headingPath()) + "\n\n";
        // 表格內容占一半以上的章節用表格提示詞（要求寫出結構與主要數值）
        int tableChars = s.chunks().stream().filter(c -> "TABLE".equals(c.kind())).mapToInt(c -> c.content().length())
                .sum();
        String prompt = tableChars * 2 >= source.length() ? prompts.tableOrSection() : prompts.section();
        return summarizeChecked(parts, "digest-section", heading + prompts.withHint(prompt), source);
    }

    /** 章節原文（補檢查用，與摘要時相同的組法）。 */
    public static String sectionSource(List<DigestChunk> chunks) {
        return String.join("\n\n", chunks.stream().map(DigestChunk::content).toList()).strip();
    }

    /**
     * 把多段文字摘要成一段：合起來不超過上限就一次摘要；否則依序裝成數段各自摘要，再合成。
     *
     * @param purpose 稽核用途（分段為 purpose + "-part"）
     */
    private Reduced reduce(List<String> parts, String purpose, String instruction) {
        List<String> packed = pack(parts, options.maxInputChars());
        if (packed.size() == 1) {
            return new Reduced(call(ModelRole.SYNTHESIS, purpose, instruction, packed.get(0)), packed.get(0), null);
        }
        List<String> partial = new ArrayList<>();
        for (String p : packed) {
            partial.add(call(ModelRole.SUMMARY, purpose + "-part", instruction, p));
        }
        String merged = String.join("\n\n", partial);
        // 分段摘要合起來仍太長：截到上限（摘要本身已是精簡內容，極少發生）
        if (merged.length() > options.maxInputChars()) {
            merged = merged.substring(0, options.maxInputChars());
        }
        return new Reduced(call(ModelRole.SYNTHESIS, purpose, instruction, merged), merged, merged);
    }

    /**
     * 摘要結果。
     *
     * @param text     摘要
     * @param input    最後一步送 LLM 的內容
     * @param partials 分段摘要合併後的內容（沒有分段為 null）
     */
    private record Reduced(String text, String input, String partials) {
    }

    /** 依序裝箱，每箱不超過上限；單段超過上限時自成一箱並截到上限。 */
    private static List<String> pack(List<String> parts, int max) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String p : parts) {
            String piece = p.length() > max ? p.substring(0, max) : p;
            if (!cur.isEmpty() && cur.length() + 2 + piece.length() > max) {
                out.add(cur.toString());
                cur.setLength(0);
            }
            if (!cur.isEmpty()) {
                cur.append("\n\n");
            }
            cur.append(piece);
        }
        if (!cur.isEmpty()) {
            out.add(cur.toString());
        }
        return out;
    }

    private String call(ModelRole role, String purpose, String instruction, String text) {
        String out = llm.call(role, purpose, instruction + "\n\n<內容>\n" + text + "\n</內容>");
        if (out == null || out.isBlank()) {
            throw new IllegalStateException("LLM 摘要回傳空白：" + purpose);
        }
        return out.strip();
    }

    /** 章節標題（無標題時為封面或前言）。 */
    public static String title(List<String> headingPath) {
        return headingPath.isEmpty() ? "（無標題：封面或前言）" : String.join(" > ", headingPath);
    }

    /**
     * 估計 token 數（沒有對應模型的 tokenizer）：中日韓字 1 字 1 token，其餘字元 4 個 1 token（無條件進位）。
     */
    public static int tokens(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        int cjk = 0;
        int other = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            Character.UnicodeScript sc = Character.UnicodeScript.of(cp);
            if (sc == Character.UnicodeScript.HAN || sc == Character.UnicodeScript.HIRAGANA
                    || sc == Character.UnicodeScript.KATAKANA || sc == Character.UnicodeScript.HANGUL) {
                cjk++;
            } else {
                other++;
            }
            i += Character.charCount(cp);
        }
        return cjk + (other + 3) / 4;
    }
}
