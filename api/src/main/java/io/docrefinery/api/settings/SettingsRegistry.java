package io.docrefinery.api.settings;

import io.docrefinery.api.config.AiProperties;
import io.docrefinery.api.config.DocrefineryProperties;
import java.time.Duration;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.util.unit.DataSize;

/**
 * 介面可調整的設定清單（唯一來源）：鍵、型別、可否依專案覆寫、範圍、預設值（取自設定檔）、說明。
 * 啟動才讀的基礎設定（資料庫、物件儲存、docling、租約、輪詢）與金鑰不在這裡，只在設定頁唯讀顯示。
 */
public class SettingsRegistry {

    /** 推理強度的可選值。 */
    private static final List<String> EFFORTS = List.of("minimal", "low", "medium", "high");

    /**
     * 一個設定的定義。
     *
     * @param defaultValue 設定檔預設值（已正規化的字串）
     */
    public record Definition(String key, String group, String label, String description, String effect,
            SettingType type, boolean projectOverridable, Double min, Double max, List<String> options,
            String defaultValue) {
    }

    private final Map<String, Definition> definitions = new LinkedHashMap<>();
    /** multipart 整體硬上限：上傳上限不得超過它。 */
    private final DataSize multipartMax;

    public SettingsRegistry(DocrefineryProperties p, AiProperties ai, DataSize multipartMax) {
        this.multipartMax = multipartMax;
        String now = "立即生效";
        // 議題歸類
        add("classify.review-threshold", "議題歸類", "待審門檻", "Jev 信心低於此值的切塊列入待審（另有歸到「其他」者）。調整後待審清單立即變動，摘要會依新的待審狀態重做受影響議題",
                now, SettingType.DOUBLE, true, 0.0, 1.0, p.classify().reviewThreshold());
        add("classify.max-content-chars", "議題歸類", "送 Jev 的內容上限（字）", "大表格切塊截斷，避免 Jev 拒絕過長輸入",
                "下次歸類生效", SettingType.INT, true, 200.0, 20000.0, p.classify().maxContentChars());
        // 表格入庫（M3）
        add("table.rule-min-ratio", "表格入庫", "規則判定比例", "列／欄標籤符合領域設定規則的比例達此值，直接判定表格類型；"
                + "未達的交給 Jev", "下次入庫生效", SettingType.DOUBLE, true, 0.1, 1.0, 0.5);
        add("table.review-threshold", "表格入庫", "Jev 分類待審門檻", "Jev 判定表格類型的信心低於此值列入待審", "下次入庫生效",
                SettingType.DOUBLE, true, 0.0, 1.0, 0.6);
        // 表格 LLM 重建（2026-11-08 實驗：讀文字一般 PDF 100%、看圖掃描檔 100%）
        definitions.put("table.llm-extraction", new Definition("table.llm-extraction", "表格入庫", "表格 LLM 重建",
                "docling 找到表格後由 LLM 重建內容並以程式驗證。OFF：只用 docling；TEXT：有文字層的頁讀文字；"
                        + "TEXT_SCAN_IMAGE：再加掃描頁看圖（會把表格截圖送雲端模型）；IMAGE：全部看圖（送截圖）",
                "下次表格入庫生效；既有文件要重新抽取表格", SettingType.ENUM, true, null, null,
                List.of("OFF", "TEXT", "TEXT_SCAN_IMAGE", "IMAGE"), "TEXT_SCAN_IMAGE"));
        add("table.llm-verify-min-rows", "表格入庫", "LLM 重建驗證門檻",
                "讀文字重建的表格，資料列數字與原文一致的比例低於此值就退回 docling 並標待審", "下次表格入庫生效",
                SettingType.DOUBLE, true, 0.0, 1.0, 0.95);
        add("table.llm-scan-agreement", "表格入庫", "看圖與 OCR 一致門檻",
                "掃描頁看圖重建的表格，與 docling OCR 逐列一致的比例低於此值時標待審（仍採用看圖結果；只依一份掃描樣本訂定）",
                "下次表格入庫生效", SettingType.DOUBLE, true, 0.0, 1.0, 0.7);
        // 圖表轉數據（2026-11-08 實驗：3 張政府統計圖數值全部與圖內文字一致）
        add("table.chart-extraction", "表格入庫", "圖表轉數據",
                "docling 判定為長條圖、折線圖、圓餅圖的圖片，送截圖給 LLM 轉成表格入庫（會把圖片送雲端模型）", "下次表格入庫生效",
                SettingType.BOOLEAN, true, null, null, true);
        // 公式看圖轉 LaTeX（2026-11-09：docling 不開公式模型時公式區塊是空的）。只能全域：解析結果依檔案雜湊跨專案共用
        add("formula.llm-extraction", "背景處理", "公式看圖轉 LaTeX",
                "docling 認出的公式區塊，依位置截圖送 LLM 轉成 LaTeX，再以程式驗證（括號平衡、區域文字層的數字都要出現），"
                        + "不通過保留原文並記在解析問題（會把公式截圖送雲端模型）", "下次解析生效；既有文件要重新解析",
                SettingType.BOOLEAN, false, null, null, true);
        add("table.chart-min-class-confidence", "表格入庫", "圖表分類信心下限",
                "docling 圖片分類信心低於此值不送（專利工程圖常以低信心被判成長條圖）", "下次表格入庫生效",
                SettingType.DOUBLE, true, 0.0, 1.0, 0.5);
        add("table.chart-label-match", "表格入庫", "圖表數值一致門檻",
                "LLM 讀出的數值與圖內文字一致的比例低於此值時標待審；從座標軸估讀的一律待審", "下次表格入庫生效",
                SettingType.DOUBLE, true, 0.0, 1.0, 0.9);
        // 公開資料更新字典（P2-3）
        add("dictionary.region-source-url", "表格入庫", "行政區公開資料來源", "內政部國土測繪中心行政區代碼 API 的位址（ListCounty、ListTown1）",
                now, SettingType.URL, false, null, null, "https://api.nlsc.gov.tw/other");
        // 表格資料查詢：指標選擇
        add("query.indicator-candidates", "表格資料查詢", "指標候選數", "依字面相近度先撈幾個候選指標交給 Jev 評分",
                now, SettingType.INT, true, 1.0, 100.0, 20);
        add("query.indicator-auto-threshold", "表格資料查詢", "指標自動採用門檻", "Jev 分數達此值且明顯領先才自動採用，否則列出候選讓使用者選",
                now, SettingType.DOUBLE, true, 0.0, 1.0, 0.8);
        add("query.indicator-margin", "表格資料查詢", "指標領先差距", "自動採用時最高分須領先第二名的差距", now, SettingType.DOUBLE, true,
                0.0, 1.0, 0.2);
        // 檢索
        add("search.candidates", "檢索", "每層候選數", "每層向量與關鍵字各撈幾筆候選", now, SettingType.INT, false, 5.0, 500.0,
                p.search().candidates());
        add("search.min-hits", "檢索", "足夠筆數", "累計至少幾筆才不再擴大範圍", now, SettingType.INT, true, 1.0, 50.0,
                p.search().minHits());
        add("search.min-score", "檢索", "向量相似度門檻", "最佳向量相似度低於此值就擴大範圍（專案＋議題 → 專案 → 全庫）", now,
                SettingType.DOUBLE, true, 0.0, 1.0, p.search().minScore());
        add("search.rerank", "檢索", "Jev 重排", "合併後以 Jev 重排前幾筆", now, SettingType.BOOLEAN, true, null, null,
                p.search().rerank());
        add("search.rerank-candidates", "檢索", "重排筆數", "送 Jev 重排的筆數上限（每筆一次 Jev 呼叫）", now, SettingType.INT,
                true, 0.0, 100.0, p.search().rerankCandidates());
        // 摘要
        add("summary.max-input-chars", "報告×議題摘要", "單次摘要字數上限", "超過就分組摘要再合成", "下次摘要生效",
                SettingType.INT, true, 1000.0, 50000.0, p.summary().maxInputChars());
        add("summary.max-points", "報告×議題摘要", "重點數上限", "每個議題最多幾個重點", "下次摘要生效", SettingType.INT, true,
                1.0, 30.0, p.summary().maxPoints());
        add("summary.max-source-chars-support", "報告×議題摘要", "支持檢查來源字數上限", "每個重點送 Jev 檢查時的來源字數；太短會把大表格截掉而誤判",
                "下次摘要生效", SettingType.INT, true, 500.0, 20000.0, p.summary().maxSourceCharsSupport());
        add("summary.support-threshold", "報告×議題摘要", "支持門檻", "Jev 判斷有來源支持的機率低於此值的重點標記待審", "下次摘要生效",
                SettingType.DOUBLE, true, 0.0, 1.0, p.summary().supportThreshold());
        add("summary.include-pending-review", "報告×議題摘要", "納入待審切塊", "待審（未確認）的切塊是否納入摘要", "下次摘要生效",
                SettingType.BOOLEAN, true, null, null, p.summary().includePendingReview());
        // RAG 檢索（階段 2）：專案可覆寫，方便不同情境選不同組合
        add("retrieval.keywords", "RAG 檢索", "LLM 抽關鍵字", "以 LLM 從問題抽關鍵字並對照專案詞彙（關閉時只用問題原文命中的詞彙）", "立即生效",
                SettingType.BOOLEAN, true, null, null, true);
        add("retrieval.use-digests", "RAG 檢索", "檢索章節摘要", "同時以章節摘要的向量檢索，命中時帶出該章節的切塊", "立即生效",
                SettingType.BOOLEAN, true, null, null, true);
        add("retrieval.vector-min-score", "RAG 檢索", "向量相似度門檻", "不設 top-k，以相似度篩選（voyage 中文查詢多在 0.35～0.55）", "立即生效",
                SettingType.DOUBLE, true, 0.0, 1.0, 0.35);
        add("retrieval.max-candidates", "RAG 檢索", "候選上限", "合併後最多保留的候選數（安全上限，不是 top-k；跨年度、多文件時要夠大）", "立即生效",
                SettingType.INT, true, 10.0, 2000.0, 300);
        add("retrieval.per-document", "RAG 檢索", "每份文件段落上限", "每份文件最多保留的候選段落，多文件時每份都涵蓋得到", "立即生效",
                SettingType.INT, true, 1.0, 200.0, 10);
        add("retrieval.multi-doc-threshold", "RAG 檢索", "多文件路徑門檻",
                "重排後相關段落分布超過這麼多份文件，改走多文件路徑（各文件摘要，不逐段篩選；適合跨年度、跨文件趨勢）", "立即生效",
                SettingType.INT, true, 1.0, 1000.0, 8);
        definitions.put("retrieval.filter", new Definition("retrieval.filter", "RAG 檢索", "篩選方式",
                "JEV：每塊由 Jev 判斷；RERANK_JEV：重排粗篩後 Jev；RERANK：只用重排；NONE：不篩選", "立即生效", SettingType.ENUM,
                true, null, null, List.of("JEV", "RERANK_JEV", "RERANK", "NONE"), "RERANK_JEV"));
        add("retrieval.jev-threshold", "RAG 檢索", "Jev 門檻", "Jev 判斷「有助於回答」的機率門檻（2026-11-08 評測 24 題：0.3 找回 100%、0.5 找回 92%）", "立即生效",
                SettingType.DOUBLE, true, 0.0, 1.0, 0.3);
        add("retrieval.rerank-threshold", "RAG 檢索", "重排門檻", "重排分數門檻", "立即生效",
                SettingType.DOUBLE, true, 0.0, 1.0, 0.3);
        add("retrieval.rerank-keep", "RAG 檢索", "重排後送 Jev 筆數", "RERANK_JEV 時重排後最多送幾筆給 Jev（評測：15 筆與 30 筆找回率相同、精確度較高）", "立即生效",
                SettingType.INT, true, 1.0, 200.0, 15);
        definitions.put("retrieval.expansion", new Definition("retrieval.expansion", "RAG 檢索", "擴展方式",
                "AUTO：由 Jev 依問題判斷；CHUNK 段落；SECTION 整個章節；SUMMARY 章節與文件摘要；DOCUMENT 全文", "立即生效",
                SettingType.ENUM, true, null, null, List.of("AUTO", "CHUNK", "SECTION", "SUMMARY", "DOCUMENT"), "AUTO"));
        add("retrieval.token-budget", "RAG 檢索", "送 LLM 的 token 上限", "超過時依序降級：全文 → 章節 → 摘要，仍超過則截斷", "立即生效",
                SettingType.INT, true, 1000.0, 200000.0, 12000);
        // 查詢 agent（RAG 階段 4）：命名策略、問題類型對應、action 開關
        definitions.put("retrieval.strategies", new Definition("retrieval.strategies", "查詢 agent", "檢索策略",
                "命名的檢索組合（JSON）：label、filter、jevThreshold、rerankThreshold、rerankKeep、expansion、tokenBudget、"
                        + "perDocument、multiDocThreshold；未寫的欄位用「RAG 檢索」設定", "立即生效", SettingType.JSON, true,
                null, null, List.of(), """
                {
                  "precise": {"label": "精準查數字", "filter": "RERANK_JEV", "jevThreshold": 0.3, "rerankKeep": 15, "expansion": "CHUNK"},
                  "section": {"label": "章節說明", "filter": "RERANK_JEV", "jevThreshold": 0.3, "rerankKeep": 15, "expansion": "SECTION"},
                  "trend": {"label": "跨文件趨勢", "filter": "RERANK", "rerankThreshold": 0.3, "expansion": "SUMMARY", "perDocument": 5, "multiDocThreshold": 1},
                  "full": {"label": "全文細讀", "filter": "RERANK_JEV", "jevThreshold": 0.3, "rerankKeep": 15, "expansion": "DOCUMENT", "tokenBudget": 30000}
                }"""));
        add("query.multi-doc-budget", "查詢 agent", "多文件 token 上限",
                "跨文件題走多文件路徑時，最多保留多少 token 的文件摘要；超過「分批彙整門檻」的部分由回答階段分批彙整",
                "立即生效", SettingType.INT, true, 1000.0, 500000.0, 60000);
        add("query.batch-token-limit", "查詢 agent", "分批彙整門檻",
                "送 LLM 的內容超過此 token 數時分批：每批先抽出相關事實（保留來源編號），再彙整成回答", "立即生效",
                SettingType.INT, true, 1000.0, 200000.0, 12000);
        // 2026-11-10：Jev 只看得到抽出的數字，分不出解析錯誤與原表如此；留待人工的發現再請 LLM 看原表截圖確認
        add("audit.llm-verify", "稽核", "LLM 看原表確認",
                "留待人工覆核的加總不符，截表格圖給 LLM 逐格比對：原表本身加不起來 → 自動排除；解析錯誤 → 給出圖上的正確數字"
                        + "（程式驗證修正後加總平衡才採信，人工按「採用修正」才寫回）（會把表格截圖送雲端模型）",
                "下次稽核生效", SettingType.BOOLEAN, true, null, null, true);
        add("audit.cause-min-confidence", "稽核", "原因判斷信心門檻",
                "表內合計與細項加總不符時，Jev 判斷原因（四捨五入、原表如此、本來就不是加總、解析錯誤）；"
                        + "信心低於此值或判為解析錯誤的留待人工覆核", "下次稽核生效", SettingType.DOUBLE, true, 0.0, 1.0,
                0.7);
        add("query.min-support", "查詢 agent", "依據不足門檻",
                "Jev 判斷回答與資料的對應度低於此值時，回答前標註「依據不足」提醒核對來源", "立即生效", SettingType.DOUBLE,
                true, 0.0, 1.0, 0.5);
        add("query.clarify-dimensions", "查詢 agent", "反問的維度",
                "期間之外，問題沒指明、資料又有多種值時要反問的維度代碼（依序，逗號分隔），例如 region、sex、age；"
                        + "只在查數字與趨勢的問題問，回答會當成表格事實的篩選", "立即生效", SettingType.STRING_LIST, true,
                null, null, "region");
        definitions.put("query.strategy-by-type", new Definition("query.strategy-by-type", "查詢 agent", "問題類型對應策略",
                "Jev 判斷的問題類型（FACT 單一事實、SECTION 章節說明、TREND 跨文件趨勢、FULL 全文）要用哪個檢索策略（JSON）",
                "立即生效", SettingType.JSON, true, null, null, List.of(), """
                {"FACT": "precise", "SECTION": "section", "TREND": "trend", "FULL": "full"}"""));
        for (String[] a : new String[][] {{"analyze", "判斷問題類型", "關閉時一律當成單一事實題"},
                {"clarify", "反問", "問題沒指明期間而資料有多個年度時，先以選項反問"},
                {"facts", "查表格事實", "數字題、趨勢題依指標直接查全部文件、全部期間的數值（不受段落上限影響）"},
                {"broaden", "擴大檢索", "檢索結果為空時，以不篩選、看摘要的條件重查一次"},
                {"graph", "依圖譜補代表文件", "問題提到多個地區或年度（或有比較字眼）時，依圖譜替每個地區、年度補一份相連文件的摘要"},
                {"report", "整理圖文報告", "回答後由 LLM 依元件目錄排出圖文版面（圖表數值須出現在引用的資料中，程式驗證不通過的圖表會拿掉）"}}) {
            add("query.actions." + a[0], "查詢 agent", "步驟：" + a[1], a[2], "立即生效", SettingType.BOOLEAN, true, null,
                    null, true);
        }
        // AI 結果快取
        add("ai.result-cache", "AI 呼叫", "結果快取", "同樣的模型、用途與完整輸入直接沿用先前結果，不再呼叫（目前用於章節與文件摘要）",
                "立即生效", SettingType.BOOLEAN, false, null, null, true);
        add("table.highlights", "表格入庫", "表格重點（LLM）", "表格摘要 JSON 算好後，由 LLM 只根據 JSON 寫 3～5 條重點，Jev 檢查依據",
                "立即生效（補產生）", SettingType.BOOLEAN, false, null, null, true);
        // 章節與文件摘要（只能全域：摘要屬於解析結果，專案間共用）
        add("digest.enabled", "章節與文件摘要", "啟用", "建完索引後以 LLM 產生章節摘要與文件摘要（RAG 父層）", "立即生效",
                SettingType.BOOLEAN, false, null, null, true);
        add("digest.section-depth", "章節與文件摘要", "章節分組深度", "取標題路徑前幾層當一個章節（1＝最上層標題）",
                "下次摘要生效；已摘要的文件要重建索引才會套用", SettingType.INT, false, 1.0, 6.0, 1);
        add("digest.max-input-chars", "章節與文件摘要", "單次摘要字數上限", "超過就分段摘要再合成", "下次摘要生效",
                SettingType.INT, false, 1000.0, 50000.0, 12000);
        add("digest.min-source-chars", "章節與文件摘要", "免摘要字數", "原文不超過此字數的章節不呼叫 LLM，直接以原文當摘要",
                "下次摘要生效", SettingType.INT, false, 0.0, 5000.0, 300);
        add("digest.concurrency", "章節與文件摘要", "同時摘要章節數", "同一份文件同時送 LLM 的章節數", "下次摘要生效",
                SettingType.INT, false, 1.0, 16.0, 4);
        add("digest.figure-filter", "章節與文件摘要", "圖片篩選", "摘要前以 Jev 判斷圖片切塊的文字（圖說、類型、圖內文字；圖片不出境），只留含關鍵數據的圖",
                "下次摘要生效", SettingType.BOOLEAN, false, null, null, true);
        add("digest.figure-threshold", "章節與文件摘要", "圖片篩選門檻", "Jev 判斷「含關鍵數據」的機率不低於此值才放進摘要（實測統計圖約 0.96，工程圖、條碼約 0.05）",
                "下次摘要生效", SettingType.DOUBLE, false, 0.0, 1.0, 0.5);
        add("digest.figure-visual-fallback", "章節與文件摘要", "圖片篩選看圖", "只看文字判斷不確定時，把圖片送給 Jev 看圖再判斷（圖片會出境；2026-11-08 核可的例外）",
                "下次摘要生效", SettingType.BOOLEAN, false, null, null, true);
        add("digest.figure-visual-low", "章節與文件摘要", "看圖區間下限", "文字判斷機率不低於此值（且低於上限）才看圖", "下次摘要生效",
                SettingType.DOUBLE, false, 0.0, 1.0, 0.2);
        add("digest.figure-visual-high", "章節與文件摘要", "看圖區間上限", "文字判斷機率低於此值（且不低於下限）才看圖", "下次摘要生效",
                SettingType.DOUBLE, false, 0.0, 1.0, 0.8);
        add("digest.quality-check", "章節與文件摘要", "Jev 品質檢查", "摘要後以 Jev 判斷「數字與敘述有原文依據」與「涵蓋主要結論」（需 Jev 金鑰）",
                "下次摘要生效", SettingType.BOOLEAN, false, null, null, true);
        add("digest.support-threshold", "章節與文件摘要", "依據門檻", "「有原文依據」機率低於此值為不合格", "下次摘要生效",
                SettingType.DOUBLE, false, 0.0, 1.0, 0.5);
        add("digest.coverage-threshold", "章節與文件摘要", "涵蓋門檻", "「涵蓋主要結論」機率低於此值為不合格", "下次摘要生效",
                SettingType.DOUBLE, false, 0.0, 1.0, 0.5);
        add("digest.max-judge-chars", "章節與文件摘要", "檢查原文字數上限", "送 Jev 檢查的原文字數，超過截斷（太短會把後段內容誤判為無依據）",
                "下次摘要生效", SettingType.INT, false, 1000.0, 50000.0, 12000);
        add("digest.rewrite", "章節與文件摘要", "不合格重寫", "不合格時附上原因重寫一次，取較好的一版；仍不合格標記待審",
                "下次摘要生效", SettingType.BOOLEAN, false, null, null, true);
        // 切塊（只能全域：切塊依內容在專案間共用）
        add("chunk.max-chars", "切塊", "正文切塊字數上限", "影響所有專案；已建索引的文件要重建索引才會套用", "重建索引後生效",
                SettingType.INT, false, 200.0, 4000.0, 800);
        add("chunk.table-summary-only", "切塊", "表格切塊只放說明", "表格切塊只放表名、欄標題、列標籤與附註，不放數值；"
                + "檢索命中表格時改用表格資料查詢取得數字", "重建索引後生效", SettingType.BOOLEAN, false, null, null, true);
        add("chunk.table-note-prefixes", "切塊", "表格附註開頭", "緊接表格、以這些字開頭的段落併入表格切塊（逗號分隔）",
                "重建索引後生效", SettingType.STRING_LIST, false, null, null, "資料來源,說明,附註,註,單位");
        // AI 呼叫（只能全域：llm 層沒有專案資訊）
        add("ai.max-retries", "AI 呼叫", "重試次數", "暫時性錯誤（429、5xx、逾時、空回應、壞 JSON）最多重試次數", now,
                SettingType.INT, false, 0.0, 10.0, ai.maxRetries());
        add("ai.retry-backoff", "AI 呼叫", "重試等待", "第一次重試前的等待，之後每次加倍", now, SettingType.DURATION, false,
                null, null, ai.retryBackoff());
        add("ai.store-content", "AI 呼叫", "稽核保存原文", "稽核紀錄是否保存遮罩後原文（預設只存雜湊與長度）", now,
                SettingType.BOOLEAN, false, null, null, ai.storeContent());
        addEnum("ai.llm.extraction-effort", "抽取推理強度", ai.llm().extractionEffort());
        addEnum("ai.llm.summary-effort", "分段摘要推理強度", ai.llm().summaryEffort());
        addEnum("ai.llm.synthesis-effort", "綜合分析推理強度", ai.llm().synthesisEffort());
        // 上傳
        add("upload.max-pdf-size", "上傳", "PDF 大小上限", "不得超過 multipart 硬上限 " + multipartMax.toMegabytes() + "MB", now,
                SettingType.DATA_SIZE, false, null, null, p.upload().maxPdfSize());
        add("upload.max-office-size", "上傳", "Office 大小上限", "整份一次解析，過大會超過引擎時限", now, SettingType.DATA_SIZE,
                false, null, null, p.upload().maxOfficeSize());
        add("upload.max-image-size", "上傳", "圖片大小上限", "", now, SettingType.DATA_SIZE, false, null, null,
                p.upload().maxImageSize());
        // 背景處理
        add("parse.text-layer-min-chars", "背景處理", "文字層可信字數", "全頁影像（掃描）頁的隱藏文字層至少幾個字才直接使用、不 OCR；"
                + "OCR 會把雙欄專利拼錯且慢 3.5 倍", "下次解析生效", SettingType.INT, false, 20.0, 10000.0, 300);
        add("layout.column-min-height", "背景處理", "分欄判定高度（%）", "左右並排的內容每欄至少佔頁高幾 % 才視為多欄頁，"
                + "檢視時依此並排顯示", "下次解析生效", SettingType.INT, false, 5.0, 90.0, 25);
        add("layout.restore-rows", "背景處理", "還原逐列清單", "文字層頁依 PDF 文字座標把被拆散的清單（專利引用文獻等）還原成一列一筆",
                "下次解析生效", SettingType.BOOLEAN, false, null, null, true);
        add("ocr.to-traditional", "背景處理", "OCR 簡轉繁", "掃描頁與圖片的 OCR 文字簡轉繁（台灣用字）", "下次解析生效",
                SettingType.BOOLEAN, false, null, null, p.ocr().toTraditional());
        add("worker.max-per-tick", "背景處理", "每輪處理上限", "每個背景工作每次輪詢最多處理幾筆，其餘下一輪再接，避免某一階段長時間獨佔",
                now, SettingType.INT, false, 1.0, 1000.0, 10);
        // 同時處理文件數（各階段一次領幾份同時處理；受 LLM／Jev 速率限制與資料庫連線數限制）
        for (String[] st : new String[][] {{"parse", "解析", "1", "吃本機解析引擎的 CPU／GPU，平行效果有限"},
                {"index", "切塊與向量索引", "2", "向量模型 API"}, {"digest", "章節與文件摘要", "2", "每份另有章節並行（同時摘要章節數）"},
                {"classify", "議題歸類", "2", "Jev"}, {"summary", "報告×議題摘要", "2", "LLM 與 Jev"},
                {"table", "表格入庫", "4", "Jev 與 LLM 表格重建，多在等網路"}, {"align", "表格歸類與維度對齊", "2", "Jev"}}) {
            add("worker.concurrency." + st[0], "背景處理", "同時處理文件數：" + st[1],
                    "此階段一次同時處理幾份文件（" + st[3] + "）；太多會撞到速率限制（429）反而變慢", now, SettingType.INT, false,
                    1.0, 8.0, Integer.parseInt(st[2]));
        }
        add("worker.enabled", "背景處理", "背景處理開關", "關閉後暫停解析、建索引、歸類、摘要的背景處理", now, SettingType.BOOLEAN,
                false, null, null, p.worker().enabled());
    }

    public List<Definition> all() {
        return List.copyOf(definitions.values());
    }

    public Optional<Definition> find(String key) {
        return Optional.ofNullable(definitions.get(key));
    }

    /**
     * 檢查並正規化值。
     *
     * @throws InvalidSettingException 型別或範圍不符
     */
    public String normalize(Definition d, String raw) {
        String v = raw == null ? "" : raw.strip();
        try {
            return switch (d.type()) {
                case INT -> {
                    int n = Integer.parseInt(v);
                    checkRange(d, n);
                    yield Integer.toString(n);
                }
                case DOUBLE -> {
                    double x = Double.parseDouble(v);
                    checkRange(d, x);
                    yield stripZeros(x);
                }
                case BOOLEAN -> {
                    if (!v.equalsIgnoreCase("true") && !v.equalsIgnoreCase("false")) {
                        throw new InvalidSettingException(d.label() + " 須為 true 或 false");
                    }
                    yield v.toLowerCase();
                }
                case DURATION -> {
                    Duration du = DurationStyle.detectAndParse(v);
                    if (du.isNegative() || du.compareTo(Duration.ofMinutes(5)) > 0) {
                        throw new InvalidSettingException(d.label() + " 須介於 0 到 5 分鐘");
                    }
                    yield v;
                }
                case DATA_SIZE -> {
                    DataSize ds = DataSize.parse(v);
                    if (ds.toBytes() <= 0 || ds.toBytes() > multipartMax.toBytes()) {
                        throw new InvalidSettingException(d.label() + " 須大於 0 且不超過 multipart 硬上限 "
                                + multipartMax.toMegabytes() + "MB");
                    }
                    yield v.toUpperCase();
                }
                case STRING_LIST -> {
                    String joined = Arrays.stream(v.split("[,，]")).map(String::strip).filter(s -> !s.isEmpty())
                            .collect(Collectors.joining(","));
                    if (joined.isEmpty()) {
                        throw new InvalidSettingException(d.label() + " 至少要有一項");
                    }
                    yield joined;
                }
                case JSON -> {
                    try {
                        yield io.docrefinery.api.table.TableRulesJson.normalize(v);
                    } catch (IllegalArgumentException e) {
                        throw new InvalidSettingException(d.label() + "：" + e.getMessage());
                    }
                }
                case URL -> {
                    java.net.URI uri = java.net.URI.create(v);
                    if (uri.getHost() == null
                            || !("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))) {
                        throw new InvalidSettingException(d.label() + " 須為 http 或 https 網址");
                    }
                    yield v;
                }
                case ENUM -> {
                    if (!d.options().contains(v)) {
                        throw new InvalidSettingException(d.label() + " 須為 " + String.join("、", d.options()));
                    }
                    yield v;
                }
            };
        } catch (NumberFormatException | IllegalStateException e) {
            throw new InvalidSettingException(d.label() + " 格式不符：" + raw);
        } catch (IllegalArgumentException e) {
            if (e instanceof InvalidSettingException ise) {
                throw ise;
            }
            throw new InvalidSettingException(d.label() + " 格式不符：" + raw);
        }
    }

    private void add(String key, String group, String label, String description, String effect, SettingType type,
            boolean projectOverridable, Double min, Double max, Object defaultValue) {
        String def = switch (defaultValue) {
            case Double x -> stripZeros(x);
            case Duration du -> du.toMillis() % 1000 == 0 ? (du.toMillis() / 1000) + "s" : du.toMillis() + "ms";
            case DataSize ds -> ds.toMegabytes() + "MB";
            default -> String.valueOf(defaultValue);
        };
        definitions.put(key, new Definition(key, group, label, description, effect, type, projectOverridable, min, max,
                List.of(), def));
    }

    /**
     * 登記一個領域的表格規則設定（table.rules.&lt;領域&gt;）：可依專案覆寫，預設為內建規則。
     * 領域來自 profiles/，啟動時逐一登記。
     */
    public void addTableRules(String domainId, String domainName) {
        addTableRules(domainId, domainName, domainId);
    }

    /**
     * 登記領域的表格規則設定；預設值取 rulesDomain 的內建規則（自訂領域用它沿用的內建領域，null＝空規則）。
     */
    public void addTableRules(String domainId, String domainName, String rulesDomain) {
        String key = tableRulesKey(domainId);
        definitions.put(key, new Definition(key, "表格入庫", "表格規則：" + domainName,
                "表格類型（列／欄標籤規則、關鍵字）、單位樣式、標籤單位字、表名樣式（JSON）。規則判斷不了的表格交給 Jev 依類型說明選擇",
                "下次入庫生效", SettingType.JSON, true, null, null, List.of(),
                io.docrefinery.api.table.TableRulesJson.defaultFor(rulesDomain == null ? domainId : rulesDomain)));
    }

    /** 領域表格規則的設定鍵。 */
    public static String tableRulesKey(String domainId) {
        return "table.rules." + domainId;
    }

    private void addEnum(String key, String label, String defaultValue) {
        definitions.put(key, new Definition(key, "AI 呼叫", label, "Muse 推理強度：越高越慢、token 越多（minimal 約 3 秒，high 約 10 秒）",
                "立即生效", SettingType.ENUM, false, null, null, EFFORTS, defaultValue));
    }

    private static void checkRange(Definition d, double x) {
        if ((d.min() != null && x < d.min()) || (d.max() != null && x > d.max())) {
            throw new InvalidSettingException(d.label() + " 須介於 " + stripZeros(d.min()) + " 到 " + stripZeros(d.max()));
        }
    }

    private static String stripZeros(double x) {
        return x == Math.rint(x) && Math.abs(x) < 1e9 ? Long.toString((long) x)
                : java.math.BigDecimal.valueOf(x).stripTrailingZeros().toPlainString();
    }
}
