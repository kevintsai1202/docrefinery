package io.docrefinery.pipeline.formula;

import io.docrefinery.core.doc.BBox;
import io.docrefinery.core.doc.Block;
import io.docrefinery.core.doc.Page;
import io.docrefinery.core.doc.ParseIssue;
import io.docrefinery.core.doc.TextBlock;
import io.docrefinery.core.doc.TextRole;
import io.docrefinery.core.doc.UnifiedDoc;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 公式看圖轉 LaTeX：docling 認得出公式區塊與位置，但不開公式模型時文字是空的（2026-11-09 實測），
 * 開了 CPU 版又慢。改成依版面框截圖給 LLM 轉 LaTeX，再以程式驗證；做法與 LlmTableRebuilder 一致。
 *
 * <p>只處理「文字是空的、或看起來還不是公式」的 FORMULA 區塊（MinerU 已給 LaTeX 的不動）。
 * text 存不含 $$ 的純 LaTeX（MarkdownRenderer 會自己包 $$）。
 *
 * <p>驗證（不再呼叫 LLM）：非空、不是 NONE、長度上限、大括號平衡、沒有 $ 或程式碼框、
 * \text{} 之外沒有中文（避免把說明文字當公式）、區域文字層的每個數字都要出現在 LaTeX 裡（文字層沒有數字就不檢查）。
 * 不通過或呼叫失敗：保留原文，記一筆 ParseIssue("formula", …)，不讓解析失敗。
 */
public final class FormulaTranscriber {

    /** 提示詞版本（快取鍵的一部分；改提示詞時遞增）。 */
    public static final String PROMPT_VERSION = "formula-v1";

    /** 送給 LLM 的提示詞。 */
    public static final String PROMPT = """
            這張圖是文件中的一個數學或統計公式。請轉成 LaTeX。
            規則：
            - 只輸出 LaTeX 本身，不要 $、$$、\\[ \\] 或程式碼框，不要任何說明。
            - 變數名稱、上下標、數字照圖上寫的，不要改寫或化簡。
            - 公式裡的中文字放在 \\text{} 內。
            - 如果圖上不是公式，只輸出 NONE。
            """;

    /** LaTeX 長度上限（超過多半是 LLM 把整段說明也輸出了）。 */
    private static final int MAX_LENGTH = 2000;
    /** 看起來已經是公式的文字（有運算或 LaTeX 記號）。 */
    private static final Pattern LOOKS_FORMULA = Pattern.compile("[\\\\^_=]");
    /** 數字（含小數）。 */
    private static final Pattern NUMBER = Pattern.compile("\\d+(?:\\.\\d+)?");
    /** \text{…} 內容（允許中文）。 */
    private static final Pattern TEXT_CMD = Pattern.compile("\\\\(?:text|mathrm|textrm|mbox)\\{[^}]*}");
    private static final Pattern CJK = Pattern.compile("[\\u4e00-\\u9fff]");

    /** 本機 PDF 來源（api 以 PDFBox 實作）。 */
    public interface Source {
        /** 範圍內的文字層，逐行（沒有文字層為空清單）。 */
        List<String> lines(int pageNo, BBox box);

        /** 範圍截圖（PNG）。 */
        byte[] crop(int pageNo, BBox box);
    }

    /** 看圖的 LLM 呼叫（api 經 LlmGateway，依圖片雜湊快取）。 */
    @FunctionalInterface
    public interface Llm {
        String image(String prompt, byte[] png, String correlationId);
    }

    /**
     * 轉錄文件中需要的公式區塊；沒有需要轉的回傳原物件。
     *
     * @param correlationId 稽核關聯 ID（例如解析任務 id）
     */
    public UnifiedDoc transcribe(UnifiedDoc doc, Source source, Llm llm, String correlationId) {
        List<ParseIssue> issues = new ArrayList<>(doc.issues());
        List<Page> pages = new ArrayList<>();
        boolean changed = false;
        for (Page page : doc.pages()) {
            List<Block> blocks = new ArrayList<>();
            boolean pageChanged = false;
            for (Block b : page.blocks()) {
                if (b instanceof TextBlock t && needsTranscription(t)) {
                    String latex = transcribeOne(t, source, llm, correlationId, issues);
                    if (latex != null) {
                        blocks.add(new TextBlock(t.id(), t.pageNo(), t.bbox(), t.furniture(), t.role(), latex,
                                t.level()));
                        pageChanged = true;
                        continue;
                    }
                    changed = true; // 有新問題紀錄
                }
                blocks.add(b);
            }
            pages.add(pageChanged ? page.withBlocks(blocks) : page);
            changed |= pageChanged;
        }
        if (!changed) {
            return doc;
        }
        return new UnifiedDoc(doc.schemaVersion(), doc.sourceName(), doc.sourceSha256(), doc.engine(),
                doc.parsedAt(), pages, issues);
    }

    /** 是否要送 LLM：有版面框的公式區塊，文字是空的或還不像公式。 */
    public static boolean needsTranscription(TextBlock t) {
        if (t.role() != TextRole.FORMULA || t.bbox() == null) {
            return false;
        }
        String text = t.text() == null ? "" : t.text().strip();
        return text.isEmpty() || !LOOKS_FORMULA.matcher(text).find();
    }

    /** 轉一塊；通過驗證回傳 LaTeX，否則記問題並回傳 null。 */
    private String transcribeOne(TextBlock t, Source source, Llm llm, String correlationId, List<ParseIssue> issues) {
        try {
            String latex = clean(llm.image(PROMPT, source.crop(t.pageNo(), t.bbox()), correlationId));
            String reason = reject(latex, source.lines(t.pageNo(), t.bbox()));
            if (reason == null) {
                return latex;
            }
            issues.add(new ParseIssue("formula", "公式轉錄未通過驗證（" + t.id() + "）：" + reason, t.pageNo()));
        } catch (RuntimeException e) {
            issues.add(new ParseIssue("formula", "公式轉錄失敗（" + t.id() + "）：" + e.getMessage(), t.pageNo()));
        }
        return null;
    }

    /** 去掉 LLM 常加的包裝：程式碼框、$$、\[ \]、$。 */
    static String clean(String out) {
        if (out == null) {
            return "";
        }
        String s = out.strip();
        s = s.replaceAll("^```[a-zA-Z]*\\s*", "").replaceAll("\\s*```$", "").strip();
        s = s.replaceAll("^\\$\\$\\s*", "").replaceAll("\\s*\\$\\$$", "").strip();
        s = s.replaceAll("^\\\\\\[\\s*", "").replaceAll("\\s*\\\\]$", "").strip();
        if (s.length() > 1 && s.startsWith("$") && s.endsWith("$")) {
            s = s.substring(1, s.length() - 1).strip();
        }
        return s;
    }

    /** 驗證 LaTeX；通過回傳 null，否則回傳原因。 */
    static String reject(String latex, List<String> regionLines) {
        if (latex.isEmpty() || latex.equalsIgnoreCase("NONE")) {
            return "模型判斷不是公式";
        }
        if (latex.length() > MAX_LENGTH) {
            return "長度超過 " + MAX_LENGTH;
        }
        if (latex.contains("$") || latex.contains("```")) {
            return "含有 $ 或程式碼框";
        }
        if (!balanced(latex)) {
            return "大括號不平衡";
        }
        if (CJK.matcher(TEXT_CMD.matcher(latex).replaceAll("")).find()) {
            return "\\text{} 以外有中文，疑似說明文字";
        }
        Set<String> missing = new LinkedHashSet<>();
        for (String line : regionLines) {
            Matcher m = NUMBER.matcher(line);
            while (m.find()) {
                if (!latex.contains(m.group())) {
                    missing.add(m.group());
                }
            }
        }
        return missing.isEmpty() ? null : "文字層的數字沒出現：" + String.join("、", missing);
    }

    /** 大括號是否平衡（忽略跳脫的 \{ \}）。 */
    private static boolean balanced(String s) {
        int depth = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length() && (s.charAt(i + 1) == '{' || s.charAt(i + 1) == '}')) {
                i++;
                continue;
            }
            if (c == '{') {
                depth++;
            } else if (c == '}' && --depth < 0) {
                return false;
            }
        }
        return depth == 0;
    }
}
