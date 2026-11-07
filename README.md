# Docrefinery（文煉）

把 PDF／掃描文件解析成可查詢的結構化資料庫，並以 MCP Tools 對外提供。解析引擎可換，行業規則用設定檔驅動。

- 架構決策：[需求討論.md](需求討論.md)；產品規劃與里程碑：[產品規劃.md](產品規劃.md)
- 開發規則：根目錄 [CLAUDE.md](CLAUDE.md)，各模組另有自己的 CLAUDE.md

## 目前進度

| 里程碑 | 狀態 | 內容 |
| --- | --- | --- |
| M1 解析底座 | ✅ | `UnifiedDoc` 統一中繼資料；Docling adapter（主力，已對真實服務驗證）；MinerU adapter（僅單元測試，未串接） |
| M2a 上傳解析任務 | ✅ | 上傳 → Docling 分批解析（每批 5 頁）→ 任務狀態；解析快取；圖片另存物件儲存；Markdown 產出與線上檢視工具 |
| M2b 點數 Gateway | 暫緩 | 等第一個付費客戶 |
| M2c LLMGateway | ✅ | 可稽核 `AuditingChatModel`（Muse Spark）、Jev（分類與重排）、Voyage（向量化）、出境遮罩、重試與 `ai_call_log` |
| M3 第一個行業模板 | 🟡 | 已完成：政府統計表格入庫（分類、正規化、驗證）、專案表格種類與維度定義、正規化對照表、維度對齊、指標解析與結構化資料查詢 API。規劃中：跨頁表格合併、文件層 metadata、抽樣核對、Embabel 稽核 PoC |
| M3.5 向量與圖譜豐富化 | 🟡 | 已完成：結構切塊（表格切塊只留說明）、覆蓋率檢查、pgvector 向量與 trigram 索引、Jev 議題歸類與人工待審改判、多層檢索、報告×議題摘要。規劃中：實體抽取、`graph` 模組 |
| M4 MCP 查詢端 | 未開始 | |

規劃與規格文件：
- M2a 設計：[docs/plans/2026-11-06-M2a-上傳解析任務.md](docs/plans/2026-11-06-M2a-上傳解析任務.md)
- GraphRAG 整合規劃：[docs/plans/2026-11-06-GraphRAG-整合規劃.md](docs/plans/2026-11-06-GraphRAG-整合規劃.md)
- M3 表格種類與維度：[docs/plans/2026-11-07-M3-表格種類與維度.md](docs/plans/2026-11-07-M3-表格種類與維度.md)

## 模組

| 目錄 | 內容 |
| --- | --- |
| [core/](core/CLAUDE.md) | `UnifiedDoc`（Document → Page → Text／Table／Image Block）、`ParserAdapter`、`ObjectStore`、`TaskStatus`、`MarkdownRenderer`、`TextEmbedder`、`DomainProfile`、`TableRules` |
| [adapters/](adapters/CLAUDE.md) | `DoclingAdapter`、`MinerUAdapter`、`PdfPageCounter`、`PageLayoutProbe`、`TextLayerRows`、`OcrTextNormalizer` |
| [storage/](storage/CLAUDE.md) | PostgreSQL（JPA + JdbcClient + Flyway V1～V14）、pgvector、S3 物件儲存（AWS SDK v2）、表格事實與查詢（`TableFactStore`、`FactQueryStore`）、專案定義（`ProjectSchemaStore`） |
| [llm/](llm/CLAUDE.md) | `AuditingChatModel`、`LlmGateway`、`JevClient`、`VoyageEmbedder`、出境遮罩與重試政策 |
| [pipeline/](pipeline/CLAUDE.md) | 結構切塊、向量索引、雙軌與多層檢索、Jev 議題歸類、報告×議題摘要、圖說補充、表格抽取／正規化／種類歸類／維度對齊／指標解析 |
| [api/](api/CLAUDE.md) | Spring Boot 應用：REST API、6 個背景 worker（解析、建索引、議題歸類、議題摘要、表格入庫、表格對齊）、線上檢視工具（`/viewer/index.html`）、專案與待審頁（`/projects/index.html`）、種類與維度頁（`/projects/schema.html`）、設定頁（`/settings/index.html`） |
| `profiles/` | 領域設定 YAML（`gov-statistics.yaml`） |
| [deploy/](deploy/CLAUDE.md) | docker-compose：docling-serve（CPU）、PostgreSQL + pgvector、RustFS（S3 相容，不使用 MinIO） |
| `e2e/` | 前端頁面的 Playwright 測試 |
| [samples/](samples/README.md) | 樣本 PDF 來源（檔案本身不進版控） |

## 環境需求

- JDK 21、Maven 3.9+、Node.js（僅 e2e 測試需要）
- Docker Desktop。映像約：docling-serve-cpu 7.6 GB、pgvector 0.6 GB、RustFS 0.4 GB
- 埠號與帳密在 [deploy/.env](deploy/.env)（PostgreSQL 對外 5433、RustFS 9000／9001、docling-serve 5001、應用 8090）

## 快速開始（PowerShell 7，於專案根目錄）

```powershell
# 1. 啟動 docling-serve、PostgreSQL、RustFS（docling 首次啟動需數十秒載入模型）
docker compose -f deploy/docker-compose.yml up -d
Invoke-RestMethod http://localhost:5001/health

# 2. 建置並啟動應用（http://localhost:8090）
mvn clean install -DskipTests
mvn -pl api spring-boot:run

# 3. 另開視窗：上傳 PDF，等解析完成（CPU 每頁約 25～74 秒，先用頁數少的檔案）
./scripts/m2a-smoke.ps1 -PdfPath samples/raw/p16-17.pdf
```

支援上傳 PDF（分批解析）、DOCX、PPTX、XLSX 與圖片（PNG、JPEG、TIFF、BMP、WEBP）；依內容判斷格式，副檔名須與內容一致，大小上限 PDF 200MB、Office 50MB、圖片 20MB（設定在 `api/src/main/resources/application.yml`）。

上傳後用瀏覽器開檢視工具：`http://localhost:8090/viewer/index.html?doc=<documentId>`（`documentId` 是上傳回應的 `documentId`，上傳當下就有）。不帶 `doc` 時也能開本機 `.md`／`.html` 或貼上內容檢視。檢視工具作法參照 task-mgr（`frontend/src/components/drive/driveMarkdown.ts`）。

API 一覽見 [api/CLAUDE.md](api/CLAUDE.md)。

## 測試（PowerShell 7）

```powershell
# 單元測試（不需外部服務）
mvn clean test 2>&1 | Tee-Object -FilePath logs/mvn-test.log

# 單元 + 整合測試（*IT，需要 Docker；Testcontainers 起臨時的 PostgreSQL、RustFS）
mvn clean verify 2>&1 | Tee-Object -FilePath logs/mvn-verify.log

# 對真實 docling-serve 的測試（*LiveTest；需先依 samples/README.md 下載樣本）
$env:DOCLING_URL = 'http://localhost:5001'
mvn clean test "-Dtest=DoclingLiveTest,ParseFlowLiveTest" "-Dsurefire.failIfNoSpecifiedTests=false" 2>&1 |
  Tee-Object -FilePath logs/mvn-live.log

# 檢視工具 e2e（應用需執行中；首次先 npm install）
Set-Location e2e; npm install; npx playwright test; Set-Location ..
```
