# Docrefinery（文煉）— 專案層級指引

把 PDF／掃描文件解析成可查詢的結構化資料庫，以 MCP Tools 對外提供。核心價值在解析之後的資料治理（清洗 → 對齊 → 驗證 → 入庫 → 查詢）；解析引擎只當黑盒子呼叫。

- 架構決策與理由：[需求討論.md](需求討論.md)（策略 C：自建核心中台 + 可插拔解析 adapter）
- 已定案事項、四層架構、MVP 里程碑、命名：[產品規劃.md](產品規劃.md)
- 使用說明與指令：[README.md](README.md)

本檔只放跨模組的規則。各模組目錄有自己的 CLAUDE.md，只開發單一模組時讀該模組的即可：
[core/CLAUDE.md](core/CLAUDE.md)、[adapters/CLAUDE.md](adapters/CLAUDE.md)、[storage/CLAUDE.md](storage/CLAUDE.md)、[llm/CLAUDE.md](llm/CLAUDE.md)、[pipeline/CLAUDE.md](pipeline/CLAUDE.md)、[mcp/CLAUDE.md](mcp/CLAUDE.md)、[api/CLAUDE.md](api/CLAUDE.md)、[deploy/CLAUDE.md](deploy/CLAUDE.md)、[frontend/CLAUDE.md](frontend/CLAUDE.md)。

## 不可違反的架構原則

1. **不改解析引擎原始碼**：docling-serve、MinerU 以官方容器 + HTTP 呼叫，不 fork、不魔改。效能靠 worker 水平擴充，不靠重寫。
2. **解析在本地**：不使用 LlamaParse 等雲端解析 API。呼叫雲端 LLM 一律經 `LLMGateway`（M2 起）；送圖片時稽核只記圖片 SHA-256，不存圖片。
   - 圖片可以送雲端模型（使用者 2026-11-08 決定取消「原檔與裁切圖片不出境」）。目前送圖的地方：摘要前的圖片篩選（`FigureFilter`，設定 `digest.figure-visual-fallback`）、掃描頁表格看圖重建（設定 `table.llm-extraction`）、圖表轉數據（設定 `table.chart-extraction`）。
3. **`UnifiedDoc` 是唯一的跨模組文件格式**：解析之後的所有模組只認 `UnifiedDoc`，不得直接讀引擎原始 JSON。
4. **主 pipeline 確定性、設定檔驅動**：解析、清洗、入庫不交給 agent 規劃器；Embabel 只用於稽核（audit）與查詢（mcp）。
5. **行業差異寫在 Industry Profile YAML**，不寫死在程式。
6. **抽出的圖檔一律另存物件儲存，不放資料庫**：資料庫內的 UnifiedDoc 只留物件鍵（`ImageBlock.sourceRef`），`dataBase64` 為 null。

## 模組地圖與相依方向

相依只能由上往下（右欄），不得反向，也不得跨過 core 直接相依其他模組的實作。

| 模組 | 狀態 | 責任 | 可相依 |
| --- | --- | --- | --- |
| `core` | ✅ M1／M2a | `UnifiedDoc` 資料結構、`ParserAdapter`、`ObjectStore` 介面、`TaskStatus` 狀態轉移 | （無專案內相依；不得相依 Spring） |
| `adapters` | ✅ M1／M2a | `ParserAdapter` 實作：Docling（主力）、MinerU（僅單元測試）；`PdfPageCounter` | core |
| `pipeline` | 🟡 M3／M3.5 | 已完成：結構切塊、覆蓋率檢查、向量化入庫、雙軌檢索合併、議題歸類與摘要、表格入庫（分類、正規化、驗證）。規劃中：跨頁表格合併 | core、llm、storage |
| `llm` | ✅ M2c | `LLMGateway`：可稽核的 Spring AI `ChatModel`（遮罩、用量紀錄）、Jev 用戶端（分類／重排）、Voyage 向量化 | core |
| `audit` | 🟡 不另立模組（2026-11-09） | 第一項「表內加總一致性」已做：程式檢查在 pipeline `table/audit/SumCheck`、存取在 storage `audit/AuditStore`、Jev 判斷原因與排程／API／頁面在 api `audit/`。暫不用 Embabel（目前只有一步判斷，沒有 evaluator 迴圈可包）；之後做對齊可疑度、異常值與 evaluator 迴圈時再評估 | core、llm、storage |
| `storage` | ✅ M3 | PostgreSQL（JPA + Flyway）、pgvector、S3 物件儲存、表格事實（doc_table／table_fact、v_fact 檢視）；DuckDB 暫不需要 | core |
| （graph） | ✅ 不另立模組（2026-11-08） | 輕量 GraphRAG：節點與邊由既有資料以 SQL 建出、不呼叫 LLM，也不用 JGraphT（目前只需鄰居與兩步查詢）。圖的存取在 storage `graph/GraphStore`、比對與挑選規則在 pipeline `retrieval/GraphCoverage`、建圖排程與 API 在 api `graph/`。見 docs/plans/2026-11-06-GraphRAG-整合規劃.md 第七節 | — |
| `mcp` | 🟡 M4 工具 | MCP 工具（`@McpTool`：專案、目錄、指標選擇、查數據、來源、段落檢索），呼叫 pipeline 服務；查詢 agent（Embabel） | core、storage、llm、pipeline |
| `api` | ✅ M2a（點數 M2b） | Spring Boot 應用：REST 上傳、任務查詢、背景解析 worker；之後加點數 Gateway | 全部 |
| `profiles/` | 🟡 領域與預設議題 | 行業 YAML（非 Maven 模組）：id、name、description、seedTopics。表格規則、種類與維度改存資料庫（設定頁、專案定義），內建預設在 api 的 `table-rules/`、`domain-templates/` | — |
| `frontend/` | 🟡 架構（2026-11-09） | 新版前端（React 19＋Vite＋TS＋Tailwind＋shadcn/ui），建置輸出提交到 api 的 `static/app/`，在 `/app/` 提供；見 [frontend/CLAUDE.md](frontend/CLAUDE.md)（非 Maven 模組） | 只呼叫 api 的 REST／SSE |
| `deploy/` | ✅ M1 | docker-compose 與環境設定（非 Maven 模組） | — |

`ParserAdapter` 介面刻意放在 core（不在 adapters），讓 pipeline 只相依 core，換引擎不必動下游。

## 跨模組契約

- **`ParserAdapter.parse` 失敗只丟 `ParserException`**（含引擎名稱），不丟其他 RuntimeException；任務狀態機依此決定重試或標記失敗。
- **`UnifiedDoc` 結構變更**：遞增 `UnifiedDoc.CURRENT_SCHEMA_VERSION`，並同步更新 adapters 的 mapper 與 fixture 測試。舊快取以版本號判斷是否重解析。
- **座標與頁碼**：頁碼 1 起算；`BBox` 為左上原點 0..1 比例。各引擎的原始座標只在 adapter 內處理。
- **溯源**：每個 Block 的 `id` 是引擎原始參照；`sourceSha256` 用於解析快取去重。下游入庫時須保留「檔案雜湊 + 頁碼 + Block id + bbox」。

## 技術基準

- Java 21、Maven 多模組、Spring Boot **4.1.1**（跟隨 Embabel 1.5.4 的相依線；Embabel 升級前不升 Boot）。
- Spring AI 版本跟隨 Embabel（1.5.4 對應 **2.0.1**）。Embabel 未提供 Spring AI BOM，根 pom 自行匯入 `spring-ai-bom` 並釘同版；升級 Embabel 時一併核對。
- Jackson **3**（`tools.jackson.*`；註解仍是 `com.fasterxml.jackson.annotation`）。常見改名：`asText()`→`asString()`、`textValue()`→`stringValue()`、`isTextual()`→`isString()`；`MissingNode.getInstance()` 取代 `missingNode()`。例外為 unchecked 的 `JacksonException`。
- 資料庫：PostgreSQL + Spring Data JPA（動態查詢條件用 Specification）+ Flyway。行業事實資料用「固定欄位 + JSONB + 依 Profile 產生 VIEW」；動態部分若 JPA 處理不好，再額外加 jOOQ（開源版只支援開源資料庫，Oracle 需商業授權）。
- 物件儲存：程式只用 S3 API（AWS SDK v2，path-style），本機用 RustFS。**不使用 MinIO**（社群版已封存、無安全修補）。
- groupId `io.docrefinery`，artifactId `docrefinery-<模組>`。

## 建置與測試

指令皆為 PowerShell 7、於專案根目錄執行，輸出 tee 到 `logs/`：

```powershell
# 只建置／測試單一模組（-am 連帶建置它相依的模組）
mvn -pl core clean test 2>&1 | Tee-Object -FilePath logs/mvn-core.log
mvn -pl adapters -am clean test 2>&1 | Tee-Object -FilePath logs/mvn-adapters.log

# 全部單元測試
mvn clean test 2>&1 | Tee-Object -FilePath logs/mvn-test.log
```

- **單元測試（`*Test`）不得相依外部服務**（docling-serve、DB、LLM、Docker）。
- **API 金鑰放專案根目錄 `.env`**（已 gitignore，不得提交、不得印出值）；api 以 `spring.config.import` 讀取，對應見 `application.yml` 的 `docrefinery.ai`。
- **需要 Docker 的整合測試命名 `*IT`**（Testcontainers 起 PostgreSQL、RustFS），只在 `mvn verify` 由 failsafe 執行；模組 pom 需宣告 `maven-failsafe-plugin`（executions 由 Boot parent 綁好）。
- **需要真實外部服務的測試命名 `*LiveTest`**，以環境變數閘控（`@EnabledIfEnvironmentVariable`），未設定時自動略過。
- **瀏覽器端測試在 `e2e/`**（Playwright），對執行中的應用跑，指令見 [api/CLAUDE.md](api/CLAUDE.md)。
- **一律加 `clean`**：VS Code 的 Java language server 會同時寫 `target/`，不 clean 的增量編譯曾出現 `NoClassDefFoundError`、「class file not found」等假錯誤。
- 收尾驗證只跑受影響模組：改 core 跑 `-pl core` 與 `-pl adapters -am`；只改 adapters 跑 `-pl adapters -am`。

## 新增模組時

1. 在根 `pom.xml` 的 `<modules>` 加入，並於 `<dependencyManagement>` 登記版本。
2. 依上表的「可相依」設定 pom 相依；不得反向相依。
3. 建立該模組自己的 `CLAUDE.md`，至少包含：責任與邊界（放什麼／不放什麼）、可相依的模組、單獨建置測試的指令、模組專屬慣例與已知陷阱。格式參考 [core/CLAUDE.md](core/CLAUDE.md)。
4. 更新本檔「模組地圖」的狀態欄。

## 樣本資料

樣本 PDF 不進版控，來源與下載方式見 [samples/README.md](samples/README.md)。新增樣本時記錄來源網址與下載日期。
