# Docrefinery（文煉）

把 PDF／掃描文件解析成可查詢的結構化資料庫，並以 MCP Tools 對外提供。解析引擎可換，行業規則用設定檔驅動。

- 架構決策：[需求討論.md](需求討論.md)；產品規劃與里程碑：[產品規劃.md](產品規劃.md)
- 開發規則：根目錄 [CLAUDE.md](CLAUDE.md)，各模組另有自己的 CLAUDE.md

## 目前進度

| 里程碑 | 狀態 | 內容 |
| --- | --- | --- |
| M1 解析底座 | ✅ | `UnifiedDoc` 統一中繼資料；Docling adapter（主力，已對真實服務驗證）；MinerU adapter（僅單元測試，未串接） |
| M2a 上傳解析任務 | ✅ | 上傳 → Docling 分批解析（每批 5 頁）→ 任務狀態；解析快取；圖片另存物件儲存；Markdown 產出與線上檢視工具 |
| M2b 點數 Gateway | 未開始 | |
| M2c LLMGateway | 未開始 | |
| M3 第一個行業模板 | 未開始 | 表格清洗入庫（政府統計） |
| M4 MCP 查詢端 | 未開始 | |

M2a 設計：[docs/plans/2026-11-06-M2a-上傳解析任務.md](docs/plans/2026-11-06-M2a-上傳解析任務.md)。

## 模組

| 目錄 | 內容 |
| --- | --- |
| [core/](core/CLAUDE.md) | `UnifiedDoc`（Document → Page → Text／Table／Image Block）、`ParserAdapter`、`ObjectStore`、`TaskStatus`、`MarkdownRenderer`、`TextEmbedder` 介面 |
| [adapters/](adapters/CLAUDE.md) | `DoclingAdapter`、`MinerUAdapter`、`PdfPageCounter` |
| [storage/](storage/CLAUDE.md) | PostgreSQL（JPA + Flyway）、S3 物件儲存（AWS SDK v2） |
| [api/](api/CLAUDE.md) | Spring Boot 應用：REST、背景解析 worker、線上檢視工具 |
| [deploy/](deploy/CLAUDE.md) | docker-compose：docling-serve（CPU）、PostgreSQL + pgvector、RustFS（S3 相容，不使用 MinIO） |
| `e2e/` | 檢視工具的 Playwright 測試 |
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

上傳後用瀏覽器開檢視工具：`http://localhost:8090/viewer/index.html?doc=<documentId>`（`documentId` 見 `GET /api/v1/tasks/{id}` 的回應）。不帶 `doc` 時也能開本機 `.md`／`.html` 或貼上內容檢視。檢視工具作法參照 task-mgr（`frontend/src/components/drive/driveMarkdown.ts`）。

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
