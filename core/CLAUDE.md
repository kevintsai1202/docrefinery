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
- `ImageBlock.innerTexts`（1.2 新增）：圖表內的標籤、數值等片段；沒有結構，不進正文 MD，日後圖表語義改由視覺模型描述。
- `ImageBlock`：adapter 剛產出時可能帶 `dataBase64`；寫入資料庫前一律由 api 的 `ImageOffloader` 移到物件儲存，之後 `sourceRef` 是物件鍵（`images/...`）。
- 引擎回報的非致命問題放 `UnifiedDoc.issues`（`ParseIssue`，1.1 版新增）；mapper 用不含 issues 的建構子，adapter 依引擎狀態以 `withIssues(...)` 附加。
- 文件層級的 `textBlocks()`、`tables()`、`images()`、`pageCount()` 是衍生方法，**不序列化**（測試有檢查）。新增衍生方法時不要用 `getXxx` 命名，否則 Jackson 會把它寫進 JSON。

## Markdown（`io.docrefinery.core.markdown.MarkdownRenderer`）

正文 MD 是預覽與日後進向量資料庫的格式；表格精確結構留在 `TableBlock` 走清洗入庫，圖表日後以視覺模型產生描述。

- 每頁前加 `<!-- page N -->`（`PAGE_MARKER`），供預覽分頁、日後切塊溯源。
- TITLE → `#`；SECTION_HEADER 層級 n → n+1 個 `#`（上限 6），無層級 → `##`。目前 Docling 未開 `do_pdf_heading_hierarchy`，標題層級都相同。
- furniture 不輸出。表格：**沒有合併儲存格 → GFM 表格**（第一列當表頭、`|` 跳脫、換行改 `<br>`）；**有合併儲存格 → HTML `<table>`** 保留 rowspan／colspan（整張表一個連續 HTML 區塊、中間不可有空行，文字跳脫 HTML）。代價是進向量資料庫的文字夾帶少量 HTML 標籤。
- `ImageBlock.innerTexts`（圖內文字）不輸出到 MD。
- 表名、圖說只輸出一次（同頁有相同 caption 的 CAPTION 文字區塊略過）；FOOTNOTE 保留。
- 圖片連結由 `ImageLinker` 決定：預設是物件鍵，預覽用取圖 API 網址。
- MD 不跳脫原文 HTML，轉成 HTML 顯示時由呼叫端跳脫。

## 向量化介面（`io.docrefinery.core.embedding.TextEmbedder`）

只有介面、尚無實作。日後由 llm 模組把 Spring AI `EmbeddingModel` 轉接成本介面，模型由設定切換；每筆向量要記錄 `modelId()`，換模型需整批重算。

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

## UnifiedDoc 1.4：分欄版面

- `Page.layout`（`ColumnLayout`）記錄多欄頁每欄的左右範圍；單欄頁為 null。區塊屬於哪一欄不另存，以 `ColumnLayout.columnOf(bbox)` 推得（0＝跨欄、-1＝欄間窄區塊或無 bbox）。
- 偵測規則：左右並排且垂直重疊才算多欄；x 範圍須實際重疊才併成同一欄（專利兩欄之間夾著一排行號）。門檻 `layout.column-min-height` 在設定頁調整。
- 重建 `Page` 一律用 `withBlocks`／`withLayout`，不要 `new Page(4 參數)`，否則會丟掉 layout。偵測在 ParseWorker 最後一步執行。
- `MarkdownRenderer` 對多欄頁輸出 `<!-- columns N -->`、`<!-- column i -->`、`<!-- /columns -->` 註解，檢視工具換成並排 div；下載的 Markdown 仍是閱讀順序。
