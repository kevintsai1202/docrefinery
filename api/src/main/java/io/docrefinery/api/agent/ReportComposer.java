package io.docrefinery.api.agent;

import io.docrefinery.llm.chat.LlmGateway;
import io.docrefinery.llm.chat.ModelRole;
import io.docrefinery.mcp.agent.QueryAgentPorts;
import io.docrefinery.pipeline.retrieval.RetrievalModels;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.DoubleSupplier;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 查詢的圖文報告：把回答與編號資料交給 LLM，依元件目錄（json-render，說明檔由前端 `scripts/catalog-prompt.ts`
 * 產生在 `prompts/report-catalog.txt`）排出 flat spec JSON，再以 {@link ReportSpec} 驗證數值與元件。
 * JSON 解析失敗或驗證後沒有內容時，附上錯誤重試一次；仍失敗回 null（前端只顯示文字回答）。
 */
public class ReportComposer {

    /** 提示詞版本（改提示要遞增，稽核紀錄分得出來）。 */
    static final String PROMPT_VERSION = "4";
    /** 每段資料送進提示的字元上限（報告只需要數字與標籤，不必整段長文）。 */
    private static final int MAX_CHARS_PER_SOURCE = 4000;

    private final LlmGateway gateway;
    private final String catalog;
    private final JsonMapper json = JsonMapper.builder().build();
    /** 收尾檢查（簡轉繁＋Jev）。 */
    private ReportChecker checker = new ReportChecker(null);
    /** Jev 判斷不通過的門檻（設定 query.min-support）。 */
    private DoubleSupplier threshold = () -> 0.5;

    public ReportComposer(LlmGateway gateway) {
        this(gateway, load());
    }

    ReportComposer(LlmGateway gateway, String catalog) {
        this.gateway = gateway;
        this.catalog = catalog;
    }

    /** 設定收尾檢查與門檻。 */
    public ReportComposer withChecker(ReportChecker checker, DoubleSupplier threshold) {
        this.checker = checker;
        this.threshold = threshold;
        return this;
    }

    /** 讀元件目錄說明。 */
    private static String load() {
        try (InputStream in = ReportComposer.class.getResourceAsStream("/prompts/report-catalog.txt")) {
            if (in == null) {
                throw new IllegalStateException("找不到 prompts/report-catalog.txt（請在 frontend 執行 scripts/catalog-prompt.ts）");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 可用的樣板（內建＋資料庫）；預設只有內建。 */
    private java.util.function.Supplier<List<ReportTemplates.Template>> templates = ReportTemplates::builtins;

    /** 設定樣板來源（之後由 ReportTemplateStore 提供內建＋專案自訂）。 */
    public ReportComposer withTemplates(java.util.function.Supplier<List<ReportTemplates.Template>> templates) {
        this.templates = templates;
        return this;
    }

    /** 產生報告版面（不知道問題類型時）。 */
    public QueryAgentPorts.Report compose(String correlationId, String question, String answer,
                                          List<RetrievalModels.Context> contexts) {
        return compose(correlationId, question, null, answer, contexts);
    }

    /**
     * 產生報告版面：依問題挑樣板（ReportTemplates.pick），挑中就照骨架排並收斂；必要元素留不到一半時改用自由版型再排一次。
     *
     * @param questionType 問題類型（FACT／SECTION／TREND／FULL），可為 null
     */
    public QueryAgentPorts.Report compose(String correlationId, String question, String questionType, String answer,
                                          List<RetrievalModels.Context> contexts) {
        ReportTemplates.Template t = ReportTemplates.pick(question, questionType, templates.get());
        if (t != null) {
            QueryAgentPorts.Report r = attempt(correlationId, templatePrompt(t, question, answer, contexts), answer, contexts, t);
            if (r.spec() != null) {
                return r;
            }
            QueryAgentPorts.Report free = attempt(correlationId, prompt(question, answer, contexts), answer, contexts, null);
            return new QueryAgentPorts.Report(free.spec(), "版型「" + t.name() + "」填不起來（" + r.note() + "），改用自由版型；" + free.note());
        }
        return attempt(correlationId, prompt(question, answer, contexts), answer, contexts, null);
    }

    /** 指定「自由版型」的樣板代號（加產時使用者可選）。 */
    public static final String FREE = "free";

    /**
     * 照使用者指定的樣板產生（加產一份）：不經自動挑選，也包含不參與自動挑選的樣板；
     * 填不起來時回傳 spec＝null 與原因，不改用自由版型（避免分頁標示的樣板與內容不符）。
     *
     * @param templateKey 樣板代號，或 {@link #FREE}
     * @throws IllegalArgumentException 不認得的樣板
     */
    public QueryAgentPorts.Report composeWith(String correlationId, String templateKey, String question,
                                              String questionType, String answer,
                                              List<RetrievalModels.Context> contexts) {
        if (FREE.equals(templateKey)) {
            return attempt(correlationId, prompt(question, answer, contexts), answer, contexts, null);
        }
        ReportTemplates.Template t = templates.get().stream().filter(x -> x.key().equals(templateKey)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("不認得的樣板：" + templateKey));
        return attempt(correlationId, templatePrompt(t, question, answer, contexts), answer, contexts, t);
    }

    /** 回答開頭的「依據不足」提醒是給文字回答看的，不帶進報告（報告會照抄成段落）。查詢與加產共用。 */
    public static String answerBody(String answer) {
        return answer == null ? "" : answer.replaceFirst("^（依據不足[^\n]*\n+", "");
    }

    /** 呼叫 LLM 排版（最多 2 次，第 2 次附上錯誤）；有樣板時照骨架收斂。 */
    private QueryAgentPorts.Report attempt(String correlationId, String prompt, String answer,
                                           List<RetrievalModels.Context> contexts, ReportTemplates.Template template) {
        String error = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            String reply = gateway.text(ModelRole.SYNTHESIS, "query-report",
                    error == null ? prompt : prompt + "\n\n上一次的輸出有問題：" + error + "\n請修正後重新輸出完整 JSON。",
                    correlationId);
            JsonNode spec;
            try {
                spec = json.readTree(strip(reply));
            } catch (JacksonException e) {
                error = "不是合法的 JSON（" + e.getOriginalMessage() + "）";
                continue;
            }
            ReportSpec.Result r = ReportSpec.validate(spec, contexts);
            if (r.spec() != null) {
                List<String> notes = new ArrayList<>();
                Object validated = r.spec();
                if (template != null) {
                    @SuppressWarnings("unchecked")
                    ReportTemplates.Conformed c0 = ReportTemplates.conform((Map<String, Object>) validated, template);
                    if (!c0.usable()) {
                        return new QueryAgentPorts.Report(null, "必要元素不足（缺 " + String.join("、", c0.missing()) + "）");
                    }
                    validated = c0.spec();
                    notes.add("版型：" + template.name() + (c0.missing().isEmpty() ? "" : "（缺 " + String.join("、", c0.missing()) + "）"));
                }
                if (!r.dropped().isEmpty()) {
                    notes.add("拿掉 " + r.dropped().size() + " 個未通過驗證的元素：" + String.join("；", r.dropped()));
                }
                @SuppressWarnings("unchecked")
                ReportChecker.Checked c = checker.check((Map<String, Object>) validated, answer, source(contexts),
                        threshold.getAsDouble(), correlationId);
                notes.addAll(c.notes());
                String note = notes.isEmpty() ? "版面驗證通過" : String.join("；", notes);
                return new QueryAgentPorts.Report(c.spec(), c.spec() == null ? "未產生圖文報告：" + note : note);
            }
            error = String.join("；", r.dropped());
        }
        return new QueryAgentPorts.Report(null, "未產生圖文報告：" + error);
    }

    /**
     * 樣板模式的提示：保留數字、圖片、段落、繁體的規則，版面改由骨架決定（取代自由版型的「優先畫圖、1～3 段」規則）。
     */
    String templatePrompt(ReportTemplates.Template t, String question, String answer, List<RetrievalModels.Context> contexts) {
        return """
                你是統計報告的版面編排者。這次的報告使用「%s」版型：%s

                依下列骨架輸出：保留每個元素的鍵與 type，依 hint 填 props（照元件目錄的欄位）；children 照骨架；
                填不出的元素整個省略（required 的盡量填）；不要新增元素、不要改 type。
                只輸出一個 JSON 物件，結構為 {"root": "...", "elements": {"<鍵>": {"type": "...", "props": {...}, "children": [...]}}}，不要輸出 hint。

                骨架：
                %s

                規則：
                1. 所有數字型元件的每個數字都必須照抄自 source 引用的資料（可去掉千分位逗號），不得計算、換算、推估或捏造；資料中找不到的數字不要放。增減、差額、比例由畫面計算，Delta 只給前後兩期的原始數值。
                2. Figure 只能引用標示［圖片］的資料，而且是照片、示意圖這類無法改畫成圖表的純圖。
                3. Paragraph 與重點的文字沿用回答的內容與〔n〕引用編號，不要加入回答沒有的結論。
                4. 所有文字一律用台灣繁體中文（不得出現簡體字或中國大陸用語）。

                元件目錄：
                %s
                %s""".formatted(t.name(), t.description(), ReportTemplates.skeleton(t), catalog, tail(question, answer, contexts));
    }

    /** 提示的尾段：問題、回答、編號資料（自由版型與樣板模式共用）。 */
    private static String tail(String question, String answer, List<RetrievalModels.Context> contexts) {
        StringBuilder data = new StringBuilder();
        for (int i = 0; i < contexts.size(); i++) {
            RetrievalModels.Context c = contexts.get(i);
            String text = c.text() == null ? "" : c.text();
            data.append("〔").append(i + 1).append("〕")
                    .append("IMAGE".equals(c.chunkKind()) ? "［圖片］" : "TABLE".equals(c.chunkKind()) ? "［表格］" : "")
                    .append(c.sourceName()).append(" 第 ").append(c.pageFrom()).append(" 頁")
                    .append(c.label() == null || c.label().isBlank() ? "" : "｜" + c.label()).append('\n')
                    .append(text.length() > MAX_CHARS_PER_SOURCE ? text.substring(0, MAX_CHARS_PER_SOURCE) + "…" : text)
                    .append("\n\n");
        }
        return "問題：" + question + "\n\n回答：\n" + answer + "\n\n資料：\n" + data;
    }

    /** 給 Jev 核對的編號資料全文。 */
    private static String source(List<RetrievalModels.Context> contexts) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < contexts.size(); i++) {
            sb.append("〔").append(i + 1).append("〕").append(contexts.get(i).text()).append("\n\n");
        }
        return sb.toString();
    }

    /** 組提示：規則、元件目錄、問題、回答、編號資料（標出圖片切塊）。 */
    String prompt(String question, String answer, List<RetrievalModels.Context> contexts) {
        StringBuilder data = new StringBuilder();
        for (int i = 0; i < contexts.size(); i++) {
            RetrievalModels.Context c = contexts.get(i);
            String text = c.text() == null ? "" : c.text();
            data.append("〔").append(i + 1).append("〕")
                    .append("IMAGE".equals(c.chunkKind()) ? "［圖片］" : "TABLE".equals(c.chunkKind()) ? "［表格］" : "")
                    .append(c.sourceName()).append(" 第 ").append(c.pageFrom()).append(" 頁")
                    .append(c.label() == null || c.label().isBlank() ? "" : "｜" + c.label()).append('\n')
                    .append(text.length() > MAX_CHARS_PER_SOURCE ? text.substring(0, MAX_CHARS_PER_SOURCE) + "…" : text)
                    .append("\n\n");
        }
        return """
                你是統計報告的版面編排者。依下面的問題、已寫好的回答與編號資料，用元件目錄排出圖文並茂、精簡易讀的繁體中文報告。

                輸出格式：只輸出一個 JSON 物件（不要 Markdown、不要說明文字），結構為
                {"root": "<根元素鍵>", "elements": {"<鍵>": {"type": "<元件>", "props": {...}, "children": ["<子元素鍵>", ...]}}}
                每個元素都要有 children 陣列（沒有子元素用 []）。

                規則：
                1. 只能用元件目錄中的元件；根元素必須是 Report，內容放在 Section 之下。
                2. 所有數字型元件（Chart、KeyFigures、DataTable、Delta、Gauge、Ranking、Progress、Heatmap、RegionMap）的每個數字都必須照抄自 source 引用的資料（可去掉千分位逗號），不得計算、換算、推估或捏造；資料中找不到的數字不要放。增減、差額、比例由畫面計算，Delta 只給前後兩期的原始數值。
                3. 有可比較的數字時優先畫 Chart（時間趨勢、地區或類別比較、組成比例），不要直接搬原始表格；DataTable 只放回答需要的少數列欄。
                4. Figure 只能引用標示［圖片］的資料，而且是照片、示意圖這類無法改畫成圖表的純圖；統計圖要改畫成 Chart。
                5. Paragraph 沿用回答的內容與〔n〕引用編號，不要加入回答沒有的結論；資料限制或依據不足用 Callout。
                6. 精簡：通常 1～3 個 Section，每個 Section 最多 1 個圖表類元件（Chart、Heatmap、RegionMap）。依內容挑最適合的元件：兩期比較用 Delta、排名用 Ranking、各縣市用 RegionMap、類別×年度用 Heatmap、重點摘要用 Highlights、原文關鍵句用 Quote、兩方說法用 Comparison、依年度的事件用 Timeline。
                7. 所有文字一律用台灣繁體中文（不得出現簡體字或中國大陸用語）；Paragraph 的文字直接照抄回答原文，不要改寫或翻譯。

                元件目錄：
                %s
                問題：%s

                回答：
                %s

                資料：
                %s""".formatted(catalog, question, answer, data);
    }

    /** 去掉模型可能包上的 ```json 圍欄與前後說明。 */
    static String strip(String reply) {
        if (reply == null) {
            return "";
        }
        String s = reply.strip();
        int start = s.indexOf('{');
        int end = s.lastIndexOf('}');
        return start >= 0 && end > start ? s.substring(start, end + 1) : s;
    }
}
