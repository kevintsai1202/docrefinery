# docrefinery-api — 模組指引

跨模組規則見 [../CLAUDE.md](../CLAUDE.md)。本模組是 Spring Boot 應用，組裝 core、adapters、storage。

## 責任與邊界

**放這裡**
- 應用進入點 `io.docrefinery.DocrefineryApplication`（放根套件，讓自動設定掃到 storage 的實體與 Repository）。
- 設定 `DocrefineryProperties`（`docrefinery.*`）與 Bean 組裝 `InfrastructureConfig`（解析引擎、物件儲存、Clock）。
- REST：`DocumentController`、`TaskController`。
- 上傳受理 `DocumentIntakeService`、任務交易 `TaskTransactions`、背景 worker `ParseWorker` + `ParseWorkerScheduler`、圖片另存 `ImageOffloader`。

**不放這裡**
- 引擎轉換邏輯（adapters）、資料表與 Repository（storage）、資料結構（core）。
- 點數（M2b）、LLMGateway（M2c）、清洗入庫（M3）尚未實作。

## 相依

core、adapters、storage；spring-boot-starter-webmvc、spring-boot-starter-validation。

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

# 預覽頁截圖（documentId 由上一步取得；首次需 npx playwright install chromium）
./scripts/preview-screenshot.ps1 -DocumentId <documentId> -OutFile logs/preview.png
```

## API

| 方法 | 路徑 | 說明 |
| --- | --- | --- |
| POST | `/api/v1/documents`（multipart `file`） | 上傳並建立任務，回 202 + 任務。快取命中直接 PARSED；同檔進行中則回傳既有任務 |
| GET | `/api/v1/tasks/{id}` | 狀態、進度（`pagesDone`／`totalPages`）、嘗試次數、`lastError`、`documentId` |
| GET | `/api/v1/documents/{id}/unified` | 合併後的 UnifiedDoc JSON |
| GET | `/api/v1/documents/{id}/markdown` | 正文 Markdown（頁首頁尾略過；圖片連到取圖 API） |
| GET | `/api/v1/documents/{id}/preview` | 預覽頁 HTML：依頁顯示文字、表格、圖片與解析問題，供人工核對 |
| GET | `/api/v1/documents/{id}/images/{file}` | 抽出的圖片；`file` 須符合 `p{頁}-{序號}.{副檔名}`，否則 400 |

## 設計要點與陷阱

- **交易邊界**：所有資料庫操作在 `TaskTransactions` 的短交易內；`ParseWorker` 不開交易，呼叫解析引擎（可能數分鐘）時不持有連線或鎖。`TaskTransactions` 獨立成 Bean 是為了避免 `@Scheduled` 同類別自我呼叫使 `@Transactional` 失效。
- worker 在交易外只持有 `ClaimedTask` 快照，不持有 JPA 實體。
- **批次大小 5 頁**：CPU 版 docling 每頁 25～74 秒，5 頁最壞約 370 秒 < docling-serve 同步上限 600 秒；10 頁會逾時。
- **租約 20 分鐘**：須大於單批最壞耗時（docling read-timeout 15 分鐘），每完成一批續租；租約過期的任務會被重新認領，嘗試次數用完則轉 FAILED。
- 失敗時已完成批次保留，重試從下一頁續跑；全部合併成功後刪除批次。
- 非 PDF（或 PDFBox 讀不到頁數）整份一次解析。
- 原始檔存物件儲存 `sources/{sha256}`（已存在略過）；解析快取鍵為（租戶、雜湊、引擎、UnifiedDoc 結構版本）。
- 測試替換解析引擎：`@TestConfiguration` 提供 `@Primary` 的假 `ParserAdapter`；排程以 `docrefinery.worker.enabled=false` 關閉，改手動呼叫 `ParseWorker.runOnce()`。
- Boot 4 測試註解位置：`org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc`（artifact `spring-boot-starter-webmvc-test`）。
- 埠 8090（8080、8088 常被其他本機專案占用）。`mvn spring-boot:run` 被中止後 Windows 上 java 子程序可能殘留，確認 8090 已釋放。
- 預覽頁（`PreviewPage`）用 commonmark 轉 HTML，`escapeHtml(true)`、`sanitizeUrls(true)`：PDF 原文可能含 HTML。頁碼標記是 HTML 註解，須在轉 HTML 前切頁。
- 取圖 API 的物件鍵由文件自己的 sha256 組成，不採用用戶端路徑；檔名白名單擋路徑穿越。
- **抽出的圖片一律另存物件儲存，不進資料庫**（使用者決定，2026-11-06）：`ImageOffloader` 在每批寫入資料庫前把 `ImageBlock.dataBase64` 寫到 `images/{sha256}/p{頁碼}-{該頁序號}.{副檔名}`，區塊改存物件鍵（`sourceRef`）、base64 清為 null。批次暫存與最終結果都不含圖片內容。
