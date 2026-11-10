# docrefinery-api — 模組指引

跨模組規則見 [../CLAUDE.md](../CLAUDE.md)。本模組是 Spring Boot 應用，組裝 core、adapters、storage、llm、pipeline。

## 責任與邊界

**放這裡**
- 應用進入點 `io.docrefinery.DocrefineryApplication`（放根套件，讓自動設定掃到 storage 的實體與 Repository）。
- 設定 `DocrefineryProperties`（`docrefinery.*`）、`AiProperties`（`docrefinery.ai.*`）、執行期設定 `RuntimeSettings`／`SettingsRegistry`，以及 Bean 組裝 `InfrastructureConfig`、`AiConfig`、`TableConfig`、`SettingsConfig`。
- REST：`DocumentController`、`TaskController`、`ProjectController`、`ProjectSchemaController`、`SearchController`、`SettingsController`、`TableController`、`DataQueryController`。
- 上傳受理 `DocumentIntakeService`、任務交易 `TaskTransactions`、6 個背景 worker（`ParseWorker`、`IndexWorker`、`ClassifyWorker`、`SummarizeWorker`、`TableWorker`、`TableAlignWorker`）與各自的 Scheduler、圖片另存 `ImageOffloader`。
- 靜態前端頁面（`src/main/resources/static/`）：線上檢視工具 `/viewer/index.html`、專案與待審頁 `/projects/index.html`、表格種類與維度定義頁 `/projects/schema.html`、執行期設定頁 `/settings/index.html`。

**不放這裡**
- 引擎轉換邏輯（adapters）、資料表與 Repository／Store（storage）、資料結構（core）、AI 出境閘道實作（llm）、切塊／歸類／摘要／表格正規化與對齊演算法（pipeline）。
- 點數 Gateway（M2b）、Embabel 版稽核（evaluator 迴圈）尚未實作；表內加總稽核見下方「稽核」。

## 相依

core、adapters、storage、llm、pipeline；spring-boot-starter-webmvc、spring-boot-starter-validation。

## 建置、測試、執行（PowerShell 7，於專案根目錄）

```powershell
# 單元測試 + *IT（需要 Docker）
mvn -pl api -am clean verify 2>&1 | Tee-Object -FilePath logs/mvn-api-verify.log

# 對真實 docling-serve 的全流程測試（樣本第 16–17 頁、每批 1 頁）
$env:DOCLING_URL = 'http://localhost:5001'
mvn -pl api -am clean test "-Dtest=ParseFlowLiveTest" "-Dsurefire.failIfNoSpecifiedTests=false" 2>&1 |
  Tee-Object -FilePath logs/mvn-api-live.log

# 啟動應用（先 docker compose up -d；預設 http://localhost:8090）
mvn -pl api -am clean install -DskipTests
mvn -pl api spring-boot:run

# 煙霧測試：上傳 → 輪詢 → 取結果
./scripts/m2a-smoke.ps1 -PdfPath samples/raw/p16-17.pdf

# 線上檢視工具：瀏覽器開 http://localhost:8090/viewer/index.html?doc=<documentId>
#（或 /api/v1/documents/<documentId>/preview 會轉過去）；不帶 doc 時可開本機 .md／.html 或貼上內容
# 截圖：./scripts/preview-screenshot.ps1 -DocumentId <documentId> -OutFile logs/preview.png

# 檢視工具 e2e（應用需執行中；首次 cd e2e; npm install）
Set-Location e2e; npx playwright test 2>&1 | Tee-Object -FilePath ../logs/e2e-viewer.log; Set-Location ..
```

## API

| 方法 | 路徑 | 說明 |
| --- | --- | --- |
| POST | `/api/v1/documents`（multipart `file`） | 上傳，回 202 `{documentId, projectId, task}`。文件 id 當下就有。**重複檔案不上傳**：同專案已有同內容（SHA-256）的文件時不新增，回 200、`duplicate: true` 與既有文件；同檔加入其他專案則新增文件，但共用解析結果、切塊與向量，各專案的議題歸類獨立；快取命中時 task 直接 PARSED，同檔進行中則共用既有任務 |
| GET | `/api/v1/tasks/{id}` | 狀態、進度（`pagesDone`／`totalPages`）、嘗試次數、`lastError`、`parsedDocumentId`（解析結果，同內容的上傳共用） |
| GET | `/api/v1/domains` | 可選的領域（`profiles/*.yaml`） |
| GET／POST | `/api/v1/projects` | 列出／建立專案 `{name, domain}`（名稱重複 409、未知領域 400） |
| GET | `/api/v1/projects/{id}` | 專案與議題清單 |
| POST | `/api/v1/projects/{id}/topic-suggestions` | 依領域取 AI 建議議題（不存檔；沒有 LLM 金鑰 503） |
| GET | `/api/v1/search?q=&projectId=&topics=&k=` | 多層檢索（專案＋議題 → 專案 → 全庫），每筆帶 `tier`、`otherProject`、溯源（文件、頁碼、Block id、標題路徑）、`vectorScore`、`relevance`（Jev）。議題須搭配專案（400）、專案不存在 404、沒有向量金鑰 503 |
| GET | `/api/v1/settings?projectId=` | 設定頁資料：可調參數生效值（來源 DEFAULT／GLOBAL／PROJECT）與唯讀資訊（金鑰只顯示前後各 4 碼） |
| PUT／DELETE | `/api/v1/settings/{key}` | 設定（`{value, projectId?, actor}`）／重設為上一層；型別、範圍、只能全域者做專案覆寫 → 400，未知鍵 404 |
| GET／POST | `/api/v1/settings/history`、`/api/v1/settings/audit/{id}/revert` | 修改紀錄與還原 |
| GET | `/api/v1/documents/{id}/summaries` | 文件的報告×議題摘要：狀態與各議題重點（含來源切塊、頁碼、Jev 支持機率、是否待審）。摘要是導覽用，數字以原文為準 |
| GET | `/api/v1/projects/{id}/summaries?topic=` | 專案內某議題的跨文件摘要 |
| GET | `/api/v1/projects/{id}/review` | 待覆核的切塊（歸到「其他」或信心低） |
| PUT | `/api/v1/documents/{id}/topics/{chunkId}` | 人工改判或確認 `{topic, reviewer}`：議題須為專案議題或「其他」（否則 400），改判後不再待審 |
| GET | `/api/v1/documents/{id}/topics` | 文件的議題歸類：狀態、各議題切塊數、切塊清單 |
| PUT | `/api/v1/projects/{id}/topics` | 整批取代議題 `[{name, description, source: AI|USER}]`，最多 254 個 |
| GET | `/api/v1/documents/{id}/unified` | 合併後的 UnifiedDoc JSON |
| GET | `/api/v1/documents/{id}/markdown` | 正文 Markdown（頁首頁尾略過；圖片連到取圖 API） |
| GET | `/api/v1/documents/{id}` | 解析結果摘要（檔名、引擎、頁數、結構版本、解析問題），供檢視工具 |
| GET | `/api/v1/documents/{id}/preview` | 302 轉到線上檢視工具 `/viewer/index.html?doc={id}` |
| GET | `/api/v1/documents/{id}/images/{file}` | 抽出的圖片；`file` 須符合 `p{頁}-{序號}.{副檔名}`，否則 400 |

背景 worker 有六個：解析（`ParseWorker`）、建索引（`IndexWorker`，需 Voyage 金鑰）、議題歸類（`ClassifyWorker`，需 Jev 與 Voyage 金鑰）、報告×議題摘要（`SummarizeWorker`，需 LLM、Jev、Voyage 金鑰）、表格入庫（`TableWorker`）、表格維度對齊（`TableAlignWorker`），共用 `docrefinery.worker.enabled`（及設定頁 `worker.enabled`）與輪詢間隔。議題歸類只處理「專案有議題、解析結果已建索引」的文件；專案議題一改，專案內文件會重新排入。表格對齊在表格入庫完成（`EXTRACTED`）後觸發；專案種類與維度定義一改，專案內已入庫文件會重設 `align_status=PENDING` 重新對齊。

**執行期設定**（設定頁 `/settings/index.html`）：門檻、上限、開關存在 DB（V10 `setting_value`、`setting_audit`），取值順序是專案覆寫 → 全域 → application.yml 預設，元件每次處理時讀 `RuntimeSettings`，改了立即生效。清單在 `SettingsRegistry`（唯一來源）；切塊與 AI 呼叫參數只能全域。啟動才讀的基礎設定與金鑰只唯讀顯示（`ReadOnlySettings` 明確白名單，不以反射傾印）。application.yml 的 `worker.enabled` 是總開關：false 時排程完全不查 DB（測試用），true 時再看設定頁的開關。

上傳可帶 `projectId`（multipart 參數），未指定放預設專案 `00000000-0000-0000-0000-000000000001`。專案設定頁：`http://localhost:8090/projects/index.html`。領域設定目錄依序找 `docrefinery.profiles.dir`、`./profiles`、`../profiles`，設定檔有誤啟動即失敗。

`/api/v1/documents/{id}` 系列的 `{id}` 是**文件 id**（上傳回應的 `documentId`），由 `document → parse_task → parsed_document` 對到解析結果；文件不存在回 404、尚未解析完成回 409。2026-11-07 前的連結用的是解析結果 id，已失效。

## 設計要點與陷阱

- **交易邊界**：所有資料庫操作在 `TaskTransactions` 的短交易內；`ParseWorker` 不開交易，呼叫解析引擎（可能數分鐘）時不持有連線或鎖。`TaskTransactions` 獨立成 Bean 是為了避免 `@Scheduled` 同類別自我呼叫使 `@Transactional` 失效。
- worker 在交易外只持有 `ClaimedTask` 快照，不持有 JPA 實體。
- **批次大小 5 頁**：CPU 版 docling 每頁 25～74 秒，5 頁最壞約 370 秒 < docling-serve 同步上限 600 秒；10 頁會逾時。
- **租約 20 分鐘**：須大於單批最壞耗時（docling read-timeout 15 分鐘），每完成一批續租；租約過期的任務會被重新認領，嘗試次數用完則轉 FAILED。
- 失敗時已完成批次保留，重試從下一頁續跑；全部合併成功後刪除批次。
- OCR 後處理：`docrefinery.ocr.to-traditional`（預設 true）時，PDF 的掃描頁與圖片檔的文字簡轉繁（見 adapters/CLAUDE.md）；在圖片另存之前執行。
- 非 PDF（或 PDFBox 讀不到頁數）整份一次解析，不先轉 PDF：docling-serve 1.38.2 實測可直接解析 DOCX（無頁概念，全歸第 1 頁）、PPTX（每張投影片一頁）、XLSX（一頁一表）。
- **上傳檢查（`UploadPolicy`）**：依檔案內容的特徵位元組判斷格式，不信任副檔名與用戶端 Content-Type；任務與物件儲存一律記判斷出的 MIME。
  - 支援：PDF、DOCX、PPTX、XLSX（zip 內主檔名判斷，不解壓）、PNG、JPEG、TIFF、BMP、WEBP。舊版 .doc／.xls／.ppt（OLE2）回 415 並提示另存新版（未驗證 docling 對舊格式的支援）。
  - 副檔名必須與內容一致，否則 415（解析引擎依副檔名選處理方式，不默默改名）。
  - 依格式的大小上限 `docrefinery.upload.max-pdf-size`（200MB）／`max-office-size`（50MB）／`max-image-size`（20MB），超過回 413。`spring.servlet.multipart.max-file-size` 是整體硬上限（Boot 預設 1MB，本專案 200MB），須不小於最大的單一格式上限；超過時由 `UploadExceptionHandler` 回中文 413。
  - 錯誤回應為 ProblemDetail（`spring.mvc.problemdetails.enabled=true`），原因在 `detail`。
  - **MockMvc 不經 Tomcat 的 multipart 大小檢查**，整體硬上限的 413 只能用實際啟動的應用驗證（例：`$env:SPRING_SERVLET_MULTIPART_MAX_FILE_SIZE='1MB'` 後上傳較大的檔）。
- 原始檔存物件儲存 `sources/{sha256}`（已存在略過）；解析快取鍵為（租戶、雜湊、引擎、UnifiedDoc 結構版本）。
- 測試替換解析引擎：`@TestConfiguration` 提供 `@Primary` 的假 `ParserAdapter`；排程以 `docrefinery.worker.enabled=false` 關閉，改手動呼叫 `ParseWorker.runOnce()`。
- Boot 4 測試註解位置：`org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc`（artifact `spring-boot-starter-webmvc-test`）。
- 埠 8090（8080、8088 常被其他本機專案占用）。
- **報告樣板**（2026-11-10）：`agent/ReportTemplates` 載入 `prompts/report-templates.json`（12 個內建，元素帶 hint／required；去掉就是合法 spec），`pick` 依關鍵詞（2 分）＋問題類型（1 分）挑樣板（autoSelect=false 不挑：資料品質報告、問答清單）；`ReportComposer` 樣板模式提示詞取代自由版型的「優先畫圖、1～3 段」規則，結果經 `conform` 照骨架收斂（多的／種類不對的拿掉、版面元件 props 用樣板的、根節點寫入 template／templateName），必要元素留不到一半改用自由版型再排一次；問題類型由 `QueryAgent` 傳入。`report_template`（V26，全域＋專案，`ReportTemplateSeeder` 啟動時寫入內建）＋`GET /api/v1/report-templates?project=`；排版目前仍讀內建檔，編輯器那期改讀資料表。提示詞版本 4。
- **報告驗證**（`agent/ReportSpec`）：元件清單與新元件的通用規則讀 `prompts/report-catalog.json`（由 frontend 產生，前後端同一份定義）；舊 8 種保留手寫驗證，其餘用 `generic`（必填文字、列舉、引用有效、數值路徑 `a.b`／`items[].value`／`values[][]` 的每個數字要在引用資料中；Quote 須是原文）。容器元件 Report／Section／Columns／Slide 會遞迴驗證子元素。提示詞版本 3。
- **稽核 LLM 看原表確認**（2026-11-10）：`AuditService.verifyPending` 處理「OPEN、已判原因、不是 INCOMPLETE、還沒確認」的發現（每輪 15 筆；排程沒有要重跑的專案時才做），`AuditLlmCheck` 依 `doc_table.bbox` 從原檔 PDF 截圖經 `LlmGateway`（purpose `audit-verify`，依圖片雜湊快取），pipeline `AuditVerifier` 驗證：修正標籤要唯一、≤3 格、修正後 `SumCheck.balances`、建議值要在文字層。SOURCE_AS_IS → AUTO_CLEARED；PARSE_ERROR 只存建議（`llm_suggest`），`POST /api/v1/audit/{id}/adopt` 才寫回 `table_fact`（issue 記原值，發現改 CONFIRMED）。設定 `audit.llm-verify`。Jev 的 `cause` 保留不覆蓋。
- **公式看圖轉 LaTeX**（2026-11-09）：`ParseWorker` 合併各批後、完成前呼叫 `FormulaStep`（`task/FormulaLlmSupport`，bean 在 `TableConfig`；沒有 LLM 金鑰時原樣）。只對 PDF。設定 `formula.llm-extraction` 只能全域（解析結果依檔案雜湊跨專案共用）。經 `LlmGateway.textWithImage`（purpose `formula-latex`），依圖片雜湊快取；稽核只記雜湊。實測 bsmi-103 摘錄 3 個公式全部通過，每個約 2.5 秒、約 420 token。既有文件要重新解析才會有 LaTeX（同檔重傳會命中解析快取）。`mvn spring-boot:run` 被中止後 Windows 上 java 子程序可能殘留，確認 8090 已釋放。
- **線上檢視工具**（`src/main/resources/static/viewer/`，唯讀）：作法參考 task-mgr 的 `driveMarkdown.ts`。
  - marked 18.1.3 + DOMPurify 3.4.17 放在 `viewer/vendor/`（含授權檔），不連外部 CDN；升版時換檔並改 `index.html` 的檔名。
  - 流程：Markdown → marked（GFM）→ DOMPurify（禁 script／iframe／form／style 等標籤與 style 屬性，連結開新分頁）→ 沙盒 iframe 的 srcdoc。Markdown 內嵌的 HTML（例如合併儲存格表格）照樣呈現；`.html` 內容略過 marked 直接淨化。
  - **沙盒旗標 `allow-same-origin allow-popups allow-popups-to-escape-sandbox`，刻意不給 `allow-scripts`**：父頁需要操作 iframe（目錄跳轉、圖片放大、插入解析問題），圖片走同源的取圖 API；只有 same-origin 與 scripts 同時給才危險，日後不可加 `allow-scripts`。父頁 CSP 只允許同源腳本，srcdoc 繼承之，另有自己的 CSP（只允許圖片與內嵌樣式）。
  - 頁碼標記 `<!-- page N -->` 在 marked 之前換成 `<div class="page-break" data-page="N">`（HTML 註解會被淨化掉）。
  - Spring 不會把 `/viewer/` 對應到 `index.html`，網址一律寫完整 `/viewer/index.html`。
  - 點過 iframe 內容後焦點在 iframe 裡，鍵盤事件要在 iframe 文件上也註冊（Esc 關閉放大圖）。
- e2e（`e2e/`，Playwright 1.58.2）：`viewer-local.spec.ts` 測貼上／本機檔案、合併儲存格 HTML 表格、惡意內容不執行；`viewer-document.spec.ts` 上傳 `samples/raw/p16-17.pdf` 走完解析後檢查檢視工具並截圖到 `logs/`；`projects.spec.ts` 測專案設定頁（AI 建議以 `page.route` 攔截，不呼叫 LLM）；`projects-review.spec.ts` 測待審區的改判與確認（待審與改判 API 以 `page.route` 攔截，後端由 `ClassifyFlowIT` 驗證）。跑 e2e 時若不想觸發 Voyage 補建索引，啟動前設 `$env:DOCREFINERY_AI_VOYAGE_API_KEY = ' '`（環境變數優先於 .env）。設定不負責啟動應用，位址可用 `DOCREFINERY_URL` 覆寫。
- 取圖 API 的物件鍵由文件自己的 sha256 組成，不採用用戶端路徑；檔名白名單擋路徑穿越。
- **抽出的圖片一律另存物件儲存，不進資料庫**（使用者決定，2026-11-06）：`ImageOffloader` 在每批寫入資料庫前把 `ImageBlock.dataBase64` 寫到 `images/{sha256}/p{頁碼}-{該頁序號}.{副檔名}`，區塊改存物件鍵（`sourceRef`）、base64 清為 null。批次暫存與最終結果都不含圖片內容。

## 解析流程（ParseWorker，2026-11-07）

- **逐頁 OCR 路由**：`PageLayoutProbe` 一次掃描；全頁影像且文字層字數 ≥ `parse.text-layer-min-chars` 的頁不 OCR（USPTO 掃描附隱藏文字層，OCR 會把雙欄拼錯），同一批依此拆成子段分別解析。
- **文字層頁逐列還原**：`layout.restore-rows` 開啟時對不 OCR 的子段呼叫 `TextLayerRows`；失敗只記 warn，不讓任務失敗。
- **合併後處理順序**：`UnifiedDocs.merge` → `FigureCaptionEnricher`（原文組圖說）→ `ColumnLayout.annotate`（分欄，門檻 `layout.column-min-height`）。分欄須最後做。
- 開發時要讓同一檔重新解析：把 `parsed_document.schema_version` 改成非目前版本的值（唯一鍵含版本，不能重複）。重啟前確認 8090 沒有舊程序佔用，否則上傳會被舊碼處理。

## 表格入庫（M3）

- `TableWorker`（`TableConfig` 組裝，與解析 worker 共用開關）：專案領域的表格規則有類型才入庫，否則 SKIPPED。Jev 沒設金鑰時只用規則。
- 圖譜（輕量 GraphRAG）：`GraphService`＋`GraphScheduler`（資料指紋變動時背景重建）；API `GET /projects/{id}/graph[?kinds=&limit=&include=]`、`GET /projects/{id}/graph/search?q=`、`GET /graph/nodes/{id}`（鄰居與內容）、`POST /projects/{id}/graph/facts`（地區×指標×年度查事實）、`POST /projects/{id}/graph/rebuild`；新版畫面 `/app/projects/<id>/graph`（3D，e2e `e2e/scripts/insight-tabs.mjs`）；舊版 `/projects/graph.html`（Cytoscape.js 3.30.4 在 `static/projects/vendor/`，MIT）待移除，e2e `e2e/scripts/graph-page.mjs`。
- 新版前端：`static/app/` 是 `frontend/` 的建置輸出（提交進版控），不要手改；`config/FrontendConfig` 讓 `/app/**` 找不到檔案且沒有副檔名時回 index.html（前端路由）。
- 查詢依據（2026-11-09）：`agent/AnswerSupport` 把回答拆成句子與表格列，每條只拿它引用的資料問 Jev（平行），平均為 `support`；整份一次判斷變異太大（同資料 0.30／0.11），逐句實測 0.72±0.01（`AnswerSupportLiveTest`）。題目允許由資料直接算出的差額、百分點與「資料中沒有」。報告不再另判整份依據（段落已確認忠於回答、圖表數字由 ReportSpec 驗證），回答開頭的「依據不足」提醒不帶進報告。和文件摘要的 `JevDigestJudge` 分開。
- 查詢圖文報告（2026-11-09）：查詢 agent 回答後多一步「整理圖文報告」（設定 `query.actions.report`），`ReportComposer` 送 LLM 排 json-render 版面，`ReportSpec` 驗證（元件目錄、圖表／關鍵數字／表格的數字須出現在引用資料、Figure 只能引用圖片切塊），失敗重試一次，仍失敗只留文字回答。結果 `outcome.report`、`outcome.sources`（編號對應的文件、頁碼、切塊種類、區塊）；檢索步驟 detail 加 `hits`（命中區塊）與 `items`（送進回答的內容）。`GET /documents/{id}/figures?blocks=` 依區塊找原圖。
- 向量空間（2026-11-09）：`VectorSpaceService` 切塊有變動時背景以 UMAP（`tech.molecules:external-umap-java`，MIT）降到 3 維存 `chunk_projection`（V24）；`GET /projects/{id}/vector-space`、`GET …/vector-space/neighbors?chunk=&k=`（pgvector 原始向量餘弦）、`POST …/vector-space/rebuild`；`GET /documents/{id}/chunks` 切塊明細。
- 稽核（第一項：表內加總一致性，2026-11-09）：`AuditService`＋`AuditScheduler`（已對齊表格的指紋變動時背景重跑）。程式 `SumCheck` 找出合計≠細項加總，Jev 判斷原因（ROUNDING／SOURCE_AS_IS／NOT_A_SUM／PARSE_ERROR），非錯誤且信心 ≥ `audit.cause-min-confidence` 自動排除，其餘待人工覆核。細項比合計少 5% 以上、且表名有「續」或同表 3 筆以上都加不滿的，標 INCOMPLETE（細項不全：需跨頁合併或補擷取，不送 Jev，留待覆核當作跨頁合併的提醒）；重跑時以位置 upsert，保留人工覆核。API `GET /projects/{id}/audit[?status=]`、`GET /projects/{id}/audit/cross-table`（跨表數值差異，參考用）、`POST /projects/{id}/audit/run`、`POST /audit/{findingId}/review`；新版畫面 `/app/projects/<id>/audit`（e2e `e2e/scripts/insight-tabs.mjs`）；舊版 `/projects/audit.html` 待移除，e2e `e2e/scripts/audit-page.mjs`。
- 待審表格：`GET /api/v1/projects/{id}/table-review[?all=true]`，依 `TableReviewScore`（無效格比例×40、缺列名+20、LLM 重建未通過+15、表格重點「注意」+15、其他問題每項+3）由高到低；畫面 `/projects/review.html?project=<id>`，e2e `e2e/scripts/review-page.mjs`。
- 重新解析舊版：`POST /api/v1/documents/reparse-outdated[?projectId=]`，把解析結構版本過期的文件改指向新任務（同檔已有新版解析則直接沿用），下游自動重跑。目前沒有權限機制，之後加權限時限管理者。
- 表格 LLM 重建：`TableLlmSupport`（有 LLM 金鑰與物件儲存才啟用）由 `parse_task.object_key` 取原檔，以 `PdfRegions`（adapters）依表格範圍取文字或截圖，經 `LlmGateway` 呼叫，結果快取在 `ai_result_cache`（鍵含提示詞版本與輸入／圖片雜湊，重新抽取不重複花費）。稽核 purpose：`table-rebuild-text`、`table-rebuild-image`。
- **表格規則存在設定頁**（DB，可隨時調整、有修改紀錄與還原、可依專案覆寫）：每個領域一個 JSON 設定 `table.rules.<領域>`（`SettingType.JSON`，`TableRulesJson` 驗證正規表示式）。內建預設在 `src/main/resources/table-rules/<領域>.json`，只在沒有設定值時使用；不寫在 profiles YAML。
- 其他設定：`table.rule-min-ratio`、`table.review-threshold`（可依專案覆寫）。
- 已知：所有 `@Scheduled` 共用一條排程執行緒，解析大檔時表格入庫會等解析完才跑。
- API：`GET /api/v1/documents/{id}/tables`、`GET /api/v1/tables/{id}/facts`；跨檔彙總直接 SQL 查 `v_fact_gov_statistics`。
- 整合測試 `TableFlowIT`。

## 專案的表格種類與維度（M3 階段 A）

- 規格：`docs/plans/2026-11-07-M3-表格種類與維度.md`。資料表 V12（`project_table_category`、`project_dimension`、`project_dimension_value`、`project_schema_audit`），存取 `storage/schema/ProjectSchemaStore`（依代碼 upsert 保留 id，刪除明確處理，每項變動留紀錄）。
- 建專案時 `ProjectController.create` 呼叫 `ProjectSchemaService.initialize` 複製範本（`src/main/resources/domain-templates/<領域>.json`）；既有專案用 `POST /api/v1/projects/{id}/schema/apply-template` 補上（不覆蓋已修改項目）。
- API：`GET /schema`、`PUT /schema/categories`、`PUT /schema/dimensions`、`GET /schema/history`；畫面 `/projects/schema.html?project=<id>`（截圖腳本 `e2e/scripts/schema-page.mjs`）。
- 範本的縣市不放有歧義的簡稱（新竹、嘉義）；改制前縣市以 `validTo`＋`replacedBy` 表示。

## 表格資料查詢 API（給 AI 與程式，之後包成 MCP）

- `DataQueryController`：`GET /api/v1/projects/{id}/data/catalog`（種類、維度與實際出現的值、期間範圍、單位）、`POST .../data/query`（種類、維度值、期間、`labelContains`；有 `groupBy` 回傳彙總，否則回傳事實與來源）、`GET .../data/facts/{factId}/source`（報告、頁碼、表名、原始儲存格、bbox、檢視網址）。
- SQL 在 `storage/table/FactQueryStore` 組成且全部參數化；維度代碼以樣式白名單檢查，不合法回 400。筆數上限 1,000。
- 彙總一律依「指標＋標準單位」分組（`table_fact.indicator` 由對齊產生），不會把不同指標或單位加在一起。
- 不要用 jsonb 的 `?` 運算子：會被 JDBC 當參數佔位，改用 `dimensions -> :k IS NOT NULL`。
- 煙霧測試：`python scripts/data-query-smoke.py <專案 id>`，摘要輸出 `logs/data-query-smoke.txt`。
- 指標選擇：`POST .../data/indicators/resolve {question, category}` → 字面相近度撈候選（`query.indicator-candidates`）→ Jev 是非題打分 → 最高分達 `query.indicator-auto-threshold` 且領先 `query.indicator-margin` 才自動採用，否則回傳候選讓使用者／AI 選；之後以 `indicators` 精確值查詢。煙霧測試 `scripts/indicator-resolve-smoke.py`。

## 處理時間軸、MCP、公開資料字典（2026-11-08）

- 時間軸：`GET /api/v1/documents/{id}/timeline`（七階段狀態、成果數量、錯誤；專案沒有議題時歸類與摘要為 SKIPPED）、`GET .../events`（SSE，每 2 秒檢查、變動才推、全部結束送 done）；畫面 `/projects/progress.html?project=<id>`。`GET .../samples`（2026-11-10）：各階段最近產出的實際資料，給新版處理動畫列清單——`{index, digest, classify, summary, table, align}` 六個 key 都在，每個最多 8 筆 `{title, sub}`、最新在前（`DocumentTimelineStore.samples`，`DocumentTimelineStoreIT`）；與 timeline 分開是為了不加重每 2～3 秒輪詢的那條 SQL。
- MCP：`McpConfig` 組裝 `docrefinery-mcp` 的工具，伺服器由 `spring-ai-starter-mcp-server-webmvc` 提供（`/mcp`，Streamable HTTP）。`DataQueryController`、`SearchController` 改呼叫 pipeline 的 `TableDataService`、`DocumentSearchService`。
- 公開資料字典：`RegionDictionarySync`（內政部國土測繪中心 ListCounty／ListTown1，位址在設定 `dictionary.region-source-url`）；`POST /projects/{id}/schema/sync/region/preview`、`.../apply`。行政區值為「縣市＋區名」，重名區名不加同義詞。套用時只重新對齊表格標題或欄列名含新增地名的文件（`TableFactStore.resetAlign(projectId, labels)`）；手動修改維度仍全部重新對齊。設定型別 `URL` 為單一 http(s) 網址，逗號不拆。
- 抽樣核對：`/api/v1/projects/{id}/checks`（sample、PUT 核對、summary）。

## 查詢的多份產出（2026-11-10）

- `report_rendition`（V28）：提問時（AskRequest.renditions）或結果頁「加產一份」（POST /api/v1/query-runs/{id}/renditions）排入；`RenditionScheduler` 等查詢結束後認領（FOR UPDATE SKIP LOCKED），用 outcome.answer／sources 還原資料，`ReportComposer.composeWith` 照指定範本重排。指定範本填不起來就 FAILED（不改用自由版型）；`free`＝自由版型。
- `ReportComposer` 是獨立 bean（查詢與加產共用）；查詢自動產的那份仍在 outcome.report，不進這張表。
- e2e：`e2e/scripts/renditions.mjs <專案> <查詢> [範本名稱]`（花一次 LLM）。
