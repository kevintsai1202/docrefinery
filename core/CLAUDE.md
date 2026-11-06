# docrefinery-core — 模組指引

跨模組規則見 [../CLAUDE.md](../CLAUDE.md)；本檔只談 core 自身，單獨開發 core 時讀這份即可。

## 責任與邊界

core 定義全系統共用的資料結構與介面，是相依圖的最底層。

**放這裡**
- 統一中繼資料 `io.docrefinery.core.doc`：`UnifiedDoc` → `Page` → `Block`（sealed：`TextBlock`／`TableBlock`／`ImageBlock`），以及 `BBox`、`TableCell`、`TextRole`、`EngineInfo`、`UnifiedDocJson`。
- 解析抽象 `io.docrefinery.core.parse`：`ParserAdapter` 介面、`ParseSource`、`ParseOptions`、`ParserException`。
- 日後的跨模組純資料型別（例如任務狀態、Industry Profile 的資料模型）。

**不放這裡**
- 任何 HTTP、資料庫、LLM、檔案系統 I/O。
- Spring 相依（含 `spring-core`）。core 只允許 Jackson 3 與 JDK；測試可用 `spring-boot-starter-test`（test scope）。
- 引擎專屬格式（Docling、MinerU 的欄位名稱只出現在 adapters）。

## 相依

- 專案內：無。
- 外部：`tools.jackson.core:jackson-databind`（版本由 Spring Boot 4.1.1 BOM 管理）。

## 建置與測試（PowerShell 7，於專案根目錄）

```powershell
mvn -pl core clean test 2>&1 | Tee-Object -FilePath logs/mvn-core.log
```

core 有改動時，也要跑下游確認沒有破壞：

```powershell
mvn -pl adapters -am clean test 2>&1 | Tee-Object -FilePath logs/mvn-adapters.log
```

## 資料結構慣例

- 全部用 **record**，建構子內做驗證與防禦性複製（`List.copyOf`），保持不可變。
- **頁碼從 1 起算**（`Page` 建構子會拒絕 < 1）。
- **`BBox` 為左上原點、0..1 比例**。建立方式：
  - 頁面點數座標 → `BBox.fromPoints(..., Origin.BOTTOM_LEFT | TOP_LEFT)`（會夾回 0..1）
  - 0..1000 正規化座標 → `BBox.fromPermille(...)`
- 引擎沒提供的值用 `null`（例如 `Page.width/height`、`Block.bbox`），不要塞假值。
- `TableBlock` 只存儲存格與跨度；`grid()` 是衍生檢視，合併儲存格的文字填滿其涵蓋範圍，未覆蓋處為空字串。
- 版面裝飾（頁首、頁尾、頁碼）以 `furniture=true` 標記保留，不在 core 或 adapter 階段刪除。
- `ImageBlock`：adapter 剛產出時可能帶 `dataBase64`；寫入資料庫前一律由 api 的 `ImageOffloader` 移到物件儲存，之後 `sourceRef` 是物件鍵（`images/...`）。
- 引擎回報的非致命問題放 `UnifiedDoc.issues`（`ParseIssue`，1.1 版新增）；mapper 用不含 issues 的建構子，adapter 依引擎狀態以 `withIssues(...)` 附加。
- 文件層級的 `textBlocks()`、`tables()`、`images()`、`pageCount()` 是衍生方法，**不序列化**（測試有檢查）。新增衍生方法時不要用 `getXxx` 命名，否則 Jackson 會把它寫進 JSON。

## JSON 序列化

- 一律經 `UnifiedDocJson`（`write`／`writePretty`／`read`），不要在各模組自建 mapper 設定。
- `Block` 以 `@JsonTypeInfo(property = "type")` 區分 `text`／`table`／`image`；新增 Block 子型別時要同時加到 `permits` 與 `@JsonSubTypes`，並補 JSON 往返測試。

## 結構變更程序

`UnifiedDoc` 及其子結構的欄位增刪改，屬跨模組契約變更：

1. 遞增 `UnifiedDoc.CURRENT_SCHEMA_VERSION`（相容的新增欄位遞增次版號，不相容變更遞增主版號）。
2. 先改 `UnifiedDocTest`（紅燈），再改實作。
3. 同步更新 adapters 的 mapper 與其 fixture 測試，跑 `mvn -pl adapters -am clean test`。

## `ParserAdapter` 契約

- `parse` 失敗只能丟 `ParserException(engine, message[, cause])`；不支援的選項（例如頁範圍）也用它，不用 `UnsupportedOperationException`。
- `ParseSource.sha256()` 只依內容、與檔名無關，是解析快取的鍵。
