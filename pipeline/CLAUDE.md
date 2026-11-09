# docrefinery-pipeline — 模組指引

跨模組規則見 [../CLAUDE.md](../CLAUDE.md)；本檔只談 pipeline 自身，單獨開發 pipeline 時讀這份即可。

## 責任與邊界

pipeline 是解析之後的**確定性**處理流程，由設定檔驅動，不交給 agent 規劃。流程依據見 [GraphRAG 整合規劃 9.1／9.2 節](../docs/plans/2026-11-06-GraphRAG-整合規劃.md)。

**放這裡**
- `chunk`：`StructuralChunker` 依結構切塊並做覆蓋率檢查。相關型別有 `Chunk`、`ChunkerOptions`、`SkippedBlock`、`ChunkResult`、`ChunkCoverageException`。
- `index`：`ChunkIndexer` 依序做切塊 → 向量化 → 透過 `DocumentChunkStore.replaceChunks` 整批寫入。
- `search`：`HybridSearch` 在指定範圍內合併兩軌結果：兩軌都命中的排最前，其次只中向量的，最後只中關鍵字的。`TieredSearch` 是多層檢索：依專案＋議題 → 專案 → 全庫由窄到寬查，再用 Jev 重排。
- `classify`：`ChunkClassifier` 為每個切塊送一題 Jev Choice，選項是專案議題加「其他」；歸到「其他」或信心低於門檻的標為待審。
- `summary`：`TopicSummarizer` 依「報告×議題」做分段摘要（超過上限時 map-reduce），經引用白名單過濾後由 Jev Noul 檢查來源支持度。
- `digest`：`DocumentDigester` 依標題路徑前 N 層分章節，以 LLM 摘要章節、合成文件摘要並向量化；短章節直接用原文，單一章節的文件摘要沿用章節。token 為估計值（中日韓字 1 字 1 token，其餘 4 字元 1 token）。有 Jev 時以 `JevDigestJudge` 兩題 Noul 檢查「有原文依據」「涵蓋主要結論」，不合格附原因重寫一次（只重做最後一步），仍不合格標待審；分段摘要的合成結果對照各段摘要判斷（不送截斷的原文）。摘要輸入先經兩步：`FullTableContent`（表格切塊換回含數值的完整表格）、`FigureFilter`（Jev 只留含關鍵數據的圖；文字不確定時看圖，見根目錄 CLAUDE.md 原則 2 的例外）。提示詞在 `DigestPrompts`（預設 V1，實驗見 `DigestPromptLiveTest`）。
- `retrieval`：`RetrievalPipeline`（RAG 階段 2）：關鍵字（詞彙命中＋LLM 抽詞對照專案詞彙）→ 向量、章節摘要向量、關鍵字三軌合併去重 → 篩選（JEV／RERANK_JEV／RERANK／NONE）→ 擴展（CHUNK／SECTION／SUMMARY／DOCUMENT，AUTO 由 Jev 判斷）→ token 預算降級；每步寫 `TraceStep`。依賴都經 `Ports`（api 的 `StoreRetrievalPorts` 實作），步驟邏輯可單元測試。Jev 篩選題目用「有助於回答（即使只回答一部分）」，嚴格寫法在多面向問題下全判不相關。
- `table/LlmTableRebuilder`：docling 找到表格後由 LLM 重建內容（設定 `table.llm-extraction`：OFF／TEXT／TEXT_SCAN_IMAGE（預設）／IMAGE）。有文字層讀範圍內文字；文字層數字不到 docling 格子三成視為掃描頁、改送截圖。驗證：資料列數字串須出現在整頁文字某行（≥ `table.llm-verify-min-rows`），範圍內數字行被涵蓋 ≥ 80%（抓漏列），不通過退回 docling 並標待審；掃描頁與 docling OCR 一致率 < `table.llm-scan-agreement` 標待審但仍採用看圖結果（依據：docs/plans/2026-11-08-表格解析方式比較.md）。成功不寫進 issues（issues 非空就會待審）。PDF 來源與 LLM 由 api 注入（`TableLlmSupport`）。
- `table/ChartTableExtractor`：圖表轉數據（設定 `table.chart-extraction`，預設開）。docling 分類為 bar／line／pie_chart 且信心 ≥ `table.chart-min-class-confidence` 的圖片送截圖，LLM 回 `isDataChart`（專利工程圖會回 false）、`valuesLabeled`、`charts[]`（一張圖可多個圖表，block id 加 `#序號`）。數值與 docling 圖內文字（innerTexts）逐段比對，一致比例 < `table.chart-label-match` 或估讀時標待審（沒有可退回的來源）。之後走一般表格的正規化、分類、對齊。數值帶 % 時去掉符號、單位記 %。期間：標籤沒有期間時取圖表標題、圖說或圖內文字的期間（`TableExtractor.withTitlePeriod`）。摘要與檢索：`FullTableContent.withCharts` 在圖片切塊後附「圖表數據：」（資料來自 `TableFactStore.chartTexts`）；建索引時 `ChunkIndexer.withCharts` 也把圖表數據附進圖片切塊再向量化。建索引早於表格入庫，所以表格入庫後由 `TableFactStore.requestChartReindex` 把「圖片切塊還沒有圖表數據」的解析結果排回重建索引（切塊已含就不再觸發）。
- `table`：`TableExtractor` 略過目錄頁（過半列有點線引導線，`isTableOfContents`）；`TableNormalizer.cleanLabel` 接回逐字拆開的數字（「2 0 2 3」）。
- `chunk`：只放結構的模式下，文字型表格（文字格 ≥ 50%）改成文字矩陣，一列一行「- 列名｜欄名：內容；…」（`StructuralChunker.textRecords`）；給摘要用的完整模式仍放 Markdown 表格。
- `table/summary`：`TableSummaryBuilder`（程式計算表格摘要 JSON，以原表欄列為單位；列依性質分開比較：增減列另計、樣本數與標準差等輔助統計不比大小（auxiliary）、比率列另成一組（kind=percent、unit %），VERSION 變更會觸發重算）、`TableHighlighter`（LLM 只看 JSON 寫重點，Jev 檢查依據）。
- `figure`：`FigureCaptionEnricher` 從全文抽取圖式說明配對回圖片區塊。
- `table`：`TableExtractor`、`TableNormalizer`、`TableClassifier`、`TableNumbers`（表格抽取、一格一筆正規化、數值與期間解析、規則＋Jev 型態分類）。
  - `TableNumbers.read`（2026-11-09）：科學記號（1.2×10⁵、1.2x10^5、3.4E-02）、格內 %／‰（格內單位優先，與欄位單位不同時記說明；‰ 上限 1000）、±誤差、截斷值（<0.1、≦、p<0.001：value 留空、valid=true）、數值後附註（a、*、†、上標數字）。誤差、附註、截斷都寫在 `issue`（不改資料表結構）。`looksNumeric` 也認這些寫法。測試 `TableNumbersReadTest`、`NormalizerSymbolsTest` 用標準寫法（樣本尚未出現）。
- `formula/FormulaTranscriber`（2026-11-09）：公式看圖轉 LaTeX。只處理有 bbox、文字空白或不像公式（沒有 `\ ^ _ =`）的 FORMULA 區塊；`text` 存不含 `$$` 的純 LaTeX。驗證：非空／非 NONE、≤2000 字、大括號平衡、無 `$`／程式碼框、`	ext{}` 外無中文、區域文字層的數字都要出現；不通過保留原文並加 `ParseIssue("formula", …)`。
- `table/align`：`TableCategorizer`（歸入專案表格種類）、`TableAligner`（列／欄標籤對齊標準維度值、單位倍率換算、抽離指標名稱與未匹配標籤）、`IndicatorName`（清理指標雜訊）、`LabelKey`（標籤正規化鍵）。
- `table/audit`：`SumCheck`（稽核第一項，表內加總一致性，確定性）。列、欄兩方向，候選細項組（同層兄弟、下一層分組、各組小計、小計＋未細分、未細分＋細項）任一組加得起來就一致。不判的情況：比率／平均／複選／分數標籤、合計小於最大細項（另一方向的比率）、細項有空值、單位不同；100% 分配表略過樣本數；隱含小計（臺灣地區）會辨識。容許誤差 (細項數＋1) × 0.5 × 10^-小數位數。驗收專案實測 409 → 77 筆，多數集中在尚未跨頁合併的續表。
- `table/query`：`IndicatorResolver`（查詢前依雙字組重疊度初篩指標候選＋Jev 是非題打分，決定自動採用或請使用者選擇）。

**不放這裡**
- Spring 設定與排程。組裝在 api 的 `AiConfig`，背景建索引在 api 的 `IndexWorker`。
- 直接寫的 SQL（放 storage）、HTTP 呼叫（放 llm）。

## 相依

- 專案內：core、llm、storage。
- 測試：`spring-boot-starter-test`（Mockito）。單元測試不連資料庫，`DocumentChunkStore` 用 mock。

## 建置與測試（PowerShell 7，於專案根目錄）

```powershell
mvn -pl pipeline -am clean test 2>&1 | Tee-Object -FilePath logs/mvn-pipeline.log
```

全流程整合測試在 api 的 `ChunkSearchIT`，需要 Docker：

```powershell
mvn -pl api -am clean verify "-Dtest=NoSuch*" "-Dsurefire.failIfNoSpecifiedTests=false" "-Dit.test=ChunkSearchIT" "-Dfailsafe.failIfNoSpecifiedTests=false" 2>&1 | Tee-Object -FilePath logs/mvn-api-it.log
```

## 切塊規則（StructuralChunker）

- 頁首頁尾一律略過，並記錄原因。判定條件是 `furniture=true`，或角色為 `PAGE_HEADER`／`PAGE_FOOTER`（引擎沒標 furniture 時用角色補判）。
- 標題會更新標題路徑。Docling 的標題層級常為 null，此時視為第 1 層。標題文字會併入其後的第一個切塊；若標題在頁尾或文件結尾、後面沒有正文，它就自成一塊，留在原頁；標題路徑仍延續到下一頁。
- 正文累積到 `maxChars`（預設 800）就切。**換頁一定切**，讓正文切塊的頁碼只有一頁、溯源明確；表格以起始頁為準。
- 單一段落超過上限時（OCR 頁常整頁一段），依句末標點 `。！？；` 和換行再切，同一個 Block id 會出現在多個切塊。
- 表格自成一塊（`ChunkKind.TABLE`）。`ChunkerOptions.tableSummaryOnly`（預設 `true`）開啟時，表格切塊只輸出「表名、欄標題、列標籤（最多 40 個）與列欄數提示」，不放數值（避免拿向量文字回答數字；檢索命中時由 API 引導改走結構化表格資料查詢）。緊接其後的重複表名 CAPTION 與附註會併入；附註指 `FOOTNOTE`，或以 `ChunkerOptions.tableNotePrefixes` 開頭的段落（預設：資料來源、說明、附註、註、單位）。這些前綴可在設定頁調整。
- 有圖說的圖片自成一塊，內容為「圖：圖說」；沒有圖說的圖片會略過，因為沒有可檢索的文字。
- **覆蓋率檢查**以「頁碼:Block id」比對：每個 Block 都必須在某個切塊或略過清單中，否則丟 `ChunkCoverageException`，該文件不入庫。
- 送去向量化的是 `embeddingText()`，也就是「標題路徑 + 換行 + 內容」。

## 議題歸類規則（ChunkClassifier）

- 以**文件**為單位：同一份解析結果可能被不同專案的文件共用，而各專案的議題清單不同。結果存在 `chunk_topic`，以「文件 × 切塊」為單位。
- 選項是專案議題，判斷依據用議題說明，沒有說明就用名稱；最後固定加「其他」。使用者議題不得命名為「其他」。
- 送給 Jev 的資料是 `heading_path` 加 `content`。`content` 會截斷到 `docrefinery.classify.max-content-chars`（預設 2000），因為表格切塊不受切塊字數上限限制，太長會被 Jev 以不可重試的 400 拒絕。
- 待審條件是歸到「其他」，或 confidence 低於 `review-threshold`（預設 0.6）。confidence 是分布集中度，不是正確率。
  - 2026-11-07 以真實 Jev 測樣本 p16-17：4 個切塊歸到 12 個政府統計議題加「其他」，全部是「就業與勞動」、confidence 1.000。樣本太單純，門檻還沒校準，要等有混合議題的報告再調。
- 任一切塊失敗（重試用盡）整份文件標 FAILED，不寫部分結果。
- **人工改判**：改判後 `topic` 為人工指定、`ai_topic` 保留 Jev 原判，且不再待審。自動歸類不會蓋掉人工結果；專案議題內容改變或重建索引時，人工結果會連同 AI 結果一起清除。只改議題順序、或原樣儲存，不會重新歸類。
- AI 建議議題時會濾掉「其他」。
- **成本**：專案議題一改，整個專案的文件都會重新歸類，每個切塊一次 Jev 呼叫。同專案內多份文件共用同一份解析結果時，每份都會各付一次。從同解析結果的文件複製結果是後續優化，尚未實作。

## 報告×議題摘要規則（TopicSummarizer）

- 以文件（報告）× 議題為單位，只摘要歸到該議題的切塊；「其他」不摘要。待審切塊預設不納入，設定為 `docrefinery.summary.include-pending-review`；排除幾筆會記在 `excluded_pending_review`。
- 切塊在提示詞中以 `[C1]`、`[C2]`… 編號，模型以編號引用來源。
  - **引用白名單**：不存在的編號剔除；沒有任何有效來源的重點整點剔除。
  - 引用編號用字串，不用整數：Muse 的 strict JSON schema 不接受 Spring AI 為整數產生的 `format: int32`（2026-11-07 實測回 400）。
- 輸入超過 `max-input-chars`（預設 6000）時，依序分組各自摘要（`SUMMARY`），再合成一次（`SYNTHESIS`）。合成仍只能引用原始編號。
- **支持檢查**：每個重點送一題 Jev Noul，判斷「來源是否明確支持這句」，機率低於 `support-threshold`（預設 0.5）就標記待審，不刪除。來源內容截斷到 `max-source-chars-support`（預設 3000）。
  - 2026-11-07 實測：用 1500 字時，引用大表格的重點因表格被截斷只得 0.14；改成 3000 字重跑同一份樣本，該點得 0.91。
- **指紋**：議題的輸入切塊 id 排序後取雜湊。worker 只重做指紋改變的議題，人工改判一個切塊只會重做相關議題；議題沒有切塊了就刪除其摘要。
- 摘要是導覽用，**數字以來源切塊原文為準**（規劃 9.1 ⑥）。
- 2026-11-07 真實 Muse＋Jev 測樣本 p16-17（來源上限 3000 字）：8 個重點，數字與原文一致，支持機率 0.89～0.98。

## 多層檢索規則（TieredSearch）

- 層級：有議題時先查 `PROJECT_TOPICS`，議題條件來自該文件在 `chunk_topic` 的歸類（含人工改判）；接著 `PROJECT`；最後 `TENANT`（全庫）。沒帶專案時只查全庫。
- 結果足夠就停：累計筆數達 `docrefinery.search.min-hits`（預設 3），**且**向量軌道的最高相似度達 `min-score`（預設 0.35）。2026-11-07 實測 voyage-4-large 中文查詢的最佳 cosine 只有 0.385～0.553，原本的 0.5 會讓一半查詢每次都擴大到全庫；0.35 只用 4 個查詢校準，資料多了再調。只看向量分數，因為關鍵字軌道的 trigram 分數尺度不同，不能拿來比。
- 跨層以切塊 id 去重，先出現的層級優先。全庫結果帶 `projectId`，API 會標 `otherProject`。
- 重排：前 `rerank-candidates` 筆（預設 20）送 Jev，每筆一次呼叫，每次查詢最多就是這麼多次。只在同層內依相關度排序，窄範圍永遠在寬範圍之前；沒有 Jev 金鑰時不重排，`relevance` 為 null。
- 範圍查詢一律經 `document → parse_task → parsed_document` 對到文件。沒有任何文件指向的舊解析（例如結構版本更新前的解析）不會被搜到。
- pgvector 0.8.6（2026-11-07 查本機 compose）：HNSW 先取 `ef_search` 個候選再套 WHERE，範圍條件嚴格時可能被濾光。`DocumentChunkStore.searchVector` 在交易內 `SET LOCAL hnsw.iterative_scan = relaxed_order` 並調高 `ef_search`，外層再依距離排序；`DocumentChunkStoreIT` 有「其他專案 60 筆更相近時，仍取回目標專案切塊」的測試。
- 尚未做：結構化數字查詢（M3 fact table）、圖譜軌道（M3.5／M4）。
- 參數（門檻、上限）由呼叫端每次傳入（`classify(…, threshold, maxChars)`、`search(…, options)`、`summarize(…, options)`、`ChunkIndexer(Supplier<StructuralChunker>)`），值來自 api 的執行期設定；pipeline 不相依 api。
- 待審在查詢時依門檻判斷（`reviewed_at IS NULL AND (topic='其他' OR confidence < 門檻)`），調門檻不必重新歸類；但會改變摘要納入的切塊，下次摘要會重做受影響議題（Muse 費用）。

## 已知限制與陷阱

- **向量維度固定 1024**（V4 的 `vector(1024)`）。`ChunkIndexer` 會在呼叫向量 API 前檢查維度。換向量模型或維度都要清空 `document_chunk`、把 `index_status` 改回 PENDING，再整批重建。改 2048 維要換成 `halfvec`，因為 HNSW 對 `vector` 的上限是 2000 維。
- **關鍵字軌道**用 `ILIKE` 搭配 trigram GIN 索引。查詢字串 3 字以上才用得到索引，2 字中文會退回循序掃描：結果正確，只是較慢。
- 小資料量時，向量軌道會把所有切塊都撈回來（候選數 50），「只中關鍵字」的情況要等資料多了才會出現。
- 表格不受 `maxChars` 限制，超大表格是單一切塊。Voyage 的輸入上限很高，目前沒問題；之後若要拆表，須保留表頭。
- 建索引失敗會標記 `FAILED` 並保留原因，不會自動重試。修正後把 `index_status` 改回 `PENDING` 即可重跑。

## 圖說（`figure/FigureCaptionEnricher`）

- 從全文找圖式說明（「FIG. N is …」「圖N為…。」），依圖號配到圖片；圖號取自圖說、圖內文字或同頁短文字（含 OCR 倒序「20 FIG.」）。圖說格式：`FIG. N（類型）：說明　圖內標示：…`。內容全取自原文，不用視覺模型。
- 須在分批合併後執行；重建 Page 用 `page.withBlocks`。

## 表格入庫、維度對齊與指標解析（`table/`，M3）

- 規則（`TableRules`：單位樣式、標籤單位字、表名樣式、類型、彙總字樣、單位換算倍率）全由呼叫端傳入（來自設定頁），pipeline 不寫死行業用字。
- **抽取與正規化（`TableExtractor`、`TableNormalizer`）**：逐表依規則的表名樣式找表名與附近文字 → `TableNormalizer` 轉一格一筆事實並驗證 → `TableClassifier` 分類（領域規則優先，判不了才問 Jev，Jev 可為 null）。
  - `TableNormalizer` 處理：多層表頭成欄標籤路徑、分組列（只有第一格有字）成上層列標籤、年度標籤欄（「６９年｜1980」）、空白千分位、全形數字、缺值記號、引擎把多列併成一格（依列標籤年份數拆，切法唯一才拆）。
  - 驗證：無法解析為單一數值、合併列拆不開、百分比超過 100 → `valid=false`；表格有問題或分類不確定 → `needsReview`。單位優先序：列標籤 → 欄標籤 → 表格「單位：」。
  - 曾試「數值遠大於同欄中位數視為合併」，總計列會大量誤判，已移除。
  - fixture：`src/test/resources/table/gov-tables.json`（`samples/raw/gov-tables.pdf` 的解析結果）。
- **表格種類與維度對齊（`table/align/`，M3 階段 B）**：
  - `TableCategorizer`：依專案定義的 `CategoryRow` 關鍵字比對表名與標籤；未命中則沿用同文件多數表格的種類；仍無法決定才問 Jev Choice。
  - `TableAligner`：依專案的 `DimensionRow` 與標準值／同義詞字典（經 `LabelKey` 正規化），將每格的列／欄標籤對齊到 `dimensions`（維度代碼 → 標準值）。處理分組列提示（如「年齡」提示下一層標籤屬年齡組）、單位字黏附（「男性(千人)」）、表頭維度名黏附（「性女」→ 性別＝女）、縣市改制（`replacedBy` 寫入標準值，原值另存 `<代碼>_published`）與單位倍率換算（`stdValue`、`stdUnit`）。
  - `IndicatorName`：對不到維度、也不是期間／單位／彙總的標籤，清理掉英文對照、括號單位、期間、拆字空白與編號後串接為 `indicator`（指標名稱），供跨表彙總分組；同時將未匹配標籤彙整為 `Unmatched` 寫入 `alignment_candidate`。
- **指標解析（`table/query/IndicatorResolver`）**：查詢前先將問題與專案指標清單做字元雙字組（Dice）重疊度排序取前 N 個候選，再平行送 Jev Noul 評分；最高分達 `threshold` 且領先第二名達 `margin` 才自動採用（`autoSelected=true`），否則回傳候選清單供使用者或 AI 選擇。
