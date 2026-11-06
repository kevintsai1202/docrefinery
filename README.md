# Docrefinery（文煉）

把 PDF／掃描文件解析成可查詢的結構化資料庫，並以 MCP Tools 對外提供。解析引擎可換，行業規則用設定檔驅動。

規劃文件：[需求討論.md](需求討論.md)、[產品規劃.md](產品規劃.md)。

## 目前進度：M2a（上傳 → 分批解析 → 任務狀態）完成

M2a 設計見 [docs/plans/2026-11-06-M2a-上傳解析任務.md](docs/plans/2026-11-06-M2a-上傳解析任務.md)；API 與執行方式見 [api/CLAUDE.md](api/CLAUDE.md)。

解析結果用瀏覽器檢視：`http://localhost:8090/viewer/index.html?doc=<documentId>`（唯讀線上檢視工具，也能開本機 .md／.html 或貼上內容）。

### M1 解析底座

| 模組 | 內容 |
| --- | --- |
| `core` | 統一中繼資料 `UnifiedDoc`（Document → Page → Block：`TextBlock`／`TableBlock`／`ImageBlock`）、`ParserAdapter` 介面、`ParseSource`、`ParseOptions` |
| `adapters` | `DoclingAdapter`（docling-serve，已對真實服務驗證）、`MinerUAdapter`（MinerU 4.0 V1 API，**尚未對真實服務驗證**） |
| `deploy` | `docker-compose.yml`：docling-serve CPU 版、PostgreSQL + pgvector；MinerU 需 GPU，先註解 |

### UnifiedDoc 慣例

- 頁碼從 1 起算。
- 座標 `BBox` 一律為「左上原點、0..1 比例」；乘上 `Page.width/height` 可換回點數（MinerU 不提供頁面尺寸）。
- 同一頁的區塊依閱讀順序排列；頁首頁尾等版面裝飾標記 `furniture=true`，保留不刪。
- 表格以儲存格＋跨度表示，`TableBlock.grid()` 展開成二維陣列。
- 文件層級提供 `textBlocks()`、`tables()`、`images()`。

## 環境需求

- JDK 21、Maven 3.9+
- Docker Desktop（docling-serve CPU 映像約 7.6 GB）

## 常用指令（PowerShell 7，於專案根目錄）

```powershell
# 啟動 docling-serve（首次啟動需數十秒載入模型）
docker compose -f deploy/docker-compose.yml up -d docling-serve
Invoke-RestMethod http://localhost:5001/health

# 單元測試（不需要任何外部服務）
mvn clean test 2>&1 | Tee-Object -FilePath logs/mvn-test.log

# docling-serve 整合測試（需先依 samples/README.md 下載樣本 PDF）
$env:DOCLING_URL = 'http://localhost:5001'
mvn clean test "-Dtest=DoclingLiveTest" "-Dsurefire.failIfNoSpecifiedTests=false" 2>&1 |
  Tee-Object -FilePath logs/mvn-docling-live.log
# 解析結果輸出於 adapters/target/m1-output/
```

埠號、帳密等可調整值在 [deploy/.env](deploy/.env)（postgres 預設對外 5433，因本機 5432 已被占用），說明見 [deploy/CLAUDE.md](deploy/CLAUDE.md)。
