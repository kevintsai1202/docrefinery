# docrefinery-pipeline — 模組指引

跨模組規則見 [../CLAUDE.md](../CLAUDE.md)；本檔只談 pipeline 自身，單獨開發 pipeline 時讀這份即可。

## 責任與邊界

pipeline 是解析之後的**確定性**處理流程，由設定檔驅動，不交給 agent 規劃。流程依據見 [GraphRAG 整合規劃 9.1／9.2 節](../docs/plans/2026-11-06-GraphRAG-整合規劃.md)。

**放這裡**
- `chunk`：`StructuralChunker` 依結構切塊並做覆蓋率檢查。相關型別有 `Chunk`、`ChunkerOptions`、`SkippedBlock`、`ChunkResult`、`ChunkCoverageException`。
- `index`：`ChunkIndexer` 依序做切塊 → 向量化 → 透過 `DocumentChunkStore.replaceChunks` 整批寫入。
- `search`：`HybridSearch` 合併兩軌檢索結果。兩軌都命中的排最前，其次只中向量的，最後只中關鍵字的。
- 之後（M3）：表格分類、欄位對齊、正規化、驗證；Jev 議題歸類、Jev 重排、報告×議題摘要。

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
- 表格自成一塊。緊接其後的重複表名 CAPTION 與附註會併入；附註指 `FOOTNOTE`，或以 `ChunkerOptions.tableNotePrefixes` 開頭的段落（預設：資料來源、說明、附註、註、單位）。這些前綴屬行業慣例，之後改由 Industry Profile 提供。
- 有圖說的圖片自成一塊，內容為「圖：圖說」；沒有圖說的圖片會略過，因為沒有可檢索的文字。
- **覆蓋率檢查**以「頁碼:Block id」比對：每個 Block 都必須在某個切塊或略過清單中，否則丟 `ChunkCoverageException`，該文件不入庫。
- 送去向量化的是 `embeddingText()`，也就是「標題路徑 + 換行 + 內容」。

## 已知限制與陷阱

- **向量維度固定 1024**（V4 的 `vector(1024)`）。`ChunkIndexer` 會在呼叫向量 API 前檢查維度。換向量模型或維度都要清空 `document_chunk`、把 `index_status` 改回 PENDING，再整批重建。改 2048 維要換成 `halfvec`，因為 HNSW 對 `vector` 的上限是 2000 維。
- **關鍵字軌道**用 `ILIKE` 搭配 trigram GIN 索引。查詢字串 3 字以上才用得到索引，2 字中文會退回循序掃描：結果正確，只是較慢。
- 小資料量時，向量軌道會把所有切塊都撈回來（候選數 50），「只中關鍵字」的情況要等資料多了才會出現。
- 表格不受 `maxChars` 限制，超大表格是單一切塊。Voyage 的輸入上限很高，目前沒問題；之後若要拆表，須保留表頭。
- 建索引失敗會標記 `FAILED` 並保留原因，不會自動重試。修正後把 `index_status` 改回 `PENDING` 即可重跑。
