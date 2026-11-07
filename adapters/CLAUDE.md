# docrefinery-adapters — 模組指引

跨模組規則見 [../CLAUDE.md](../CLAUDE.md)；資料結構慣例見 [../core/CLAUDE.md](../core/CLAUDE.md)。本檔只談解析適配層。

## 責任與邊界

把外部解析引擎包成 `ParserAdapter`：送檔案給引擎 → 取回原始 JSON → 轉成 `UnifiedDoc`。

**放這裡**
- 各引擎的傳輸（HTTP 呼叫）與轉換（原始 JSON → `UnifiedDoc`）。
- 引擎設定 record（`DoclingSettings`、`MinerUSettings`）。

**不放這裡**
- 清洗、分類、欄位對齊、入庫（屬 pipeline）。adapter 只做「忠實轉換」，不修正引擎的辨識錯誤。
- Spring Bean 組裝、`@ConfigurationProperties`（屬 api 模組，M2 起）。本模組的類別以建構子注入 `RestClient`，可直接 `new` 或用 `XxxAdapter.create(settings)`。
- 修改引擎本身。引擎是黑盒子，只透過其公開 HTTP API 呼叫。

## 相依

- 專案內：core。
- 外部：`spring-web`（`RestClient`）、Jackson 3、jsoup（解析 HTML 表格）。

## 建置與測試（PowerShell 7，於專案根目錄）

```powershell
# 單元測試（不需任何外部服務）
mvn -pl adapters -am clean test 2>&1 | Tee-Object -FilePath logs/mvn-adapters.log

# docling-serve 整合測試：先啟動服務（見 ../deploy/CLAUDE.md）並下載樣本（見 ../samples/README.md）
$env:DOCLING_URL = 'http://localhost:5001'   # 埠號需與 deploy/.env 的 DOCLING_HOST_PORT 一致
mvn -pl adapters -am clean test "-Dtest=DoclingLiveTest" "-Dsurefire.failIfNoSpecifiedTests=false" 2>&1 |
  Tee-Object -FilePath logs/mvn-docling-live.log
# 輸出：adapters/target/m1-output/p<頁>.unified.json，供人工檢查表格品質
```

## 引擎現況

| 引擎 | 類別 | 狀態 |
| --- | --- | --- |
| docling-serve | `DoclingAdapter`、`DoclingDocumentMapper` | **主力**。已對 docling-serve 1.38.2（CPU 版）實測；fixture 為真實錄製回應 |
| MinerU 4.0 | `MinerUAdapter`、`MinerUContentListMapper`、`HtmlTableParser` | **只做 adapter 與單元測試，暫不串接**。傳輸層的回應欄位依官方文件推定，未對真實服務驗證；有 GPU 主機前不要擴充傳輸層 |

## 結構慣例：傳輸與轉換分離

- **Mapper 是純函式**：`XxxMapper.map(JsonNode, sourceName, sha256, EngineInfo)`，不做 I/O，用錄製的 JSON fixture 測試。所有轉換邏輯放這裡。
- **Adapter 只管傳輸**：組請求、處理 HTTP 錯誤與引擎狀態、呼叫 mapper。
- 錯誤一律包成 `ParserException(ENGINE, ...)`，包含 `RestClientException`、JSON 解析失敗、引擎回報失敗、不支援的選項。

## 新增引擎的步驟

1. 先對真實服務錄一份回應，放到 `src/test/resources/<引擎>/`，並在同目錄 README 註明引擎版本與錄製日期。無法取得真實回應時，fixture 檔名標 `synthetic` 並說明依據哪份文件。
2. 先寫 mapper 測試（紅燈）→ 實作 mapper。
3. 用 `MockRestServiceServer` 測傳輸流程 → 實作 adapter。
4. 寫 `<引擎>LiveTest`，以環境變數閘控。

## Docling 要點（已實測）

- 端點 `POST /v1/convert/file`（同步），multipart 欄位：`files`（必須帶檔名，引擎靠副檔名判斷格式）、`to_formats=json`、`image_export_mode=embedded`、`table_mode`、`do_ocr`、`document_timeout`。
- 頁範圍 `page_range` 是「起、迄」兩個值：**同一欄位送兩次**（例 `page_range=16`、`page_range=16`）。
- 回應 `status` 為 `success`／`partial_success`／`skipped`／`failure`；內容在 `document.json_content`（DoclingDocument）。
- 引擎版本：`GET /version` 的 `docling-serve` 欄位，查一次後快取；查不到記為 null，不影響解析。
- **閱讀順序要走 `body` 樹**：`texts`／`tables`／`pictures` 是依型別分開的清單，不是閱讀順序。依 `$ref` 深度優先走訪 `body`（群組可巢狀），再走 `furniture`，最後補沒被引用的孤兒項目。
- 座標 `coord_origin` 常為 `BOTTOMLEFT`，需用 `pages[頁碼].size.height` 翻轉 y；表格儲存格內的 bbox 則是 `TOPLEFT`。
- `prov` 是陣列，取第一個；`pages` 是以字串頁碼為鍵的物件。
- 表格的表名、註解是表格的子節點（`captions`、`footnotes`），會緊接在表格後成為文字區塊；表名另外寫入 `TableBlock.caption`。
- **圖片的子節點**：Docling 會把圖表內辨識出的標籤、數值都掛成圖片的子文字（實測第 17 頁一張圖 40 個：2 個 label=caption 的圖標題 + 38 個標籤數字，且 `captions[]` 為空）。處理規則：列在 `captions[]` 的照表格方式輸出成文字區塊；未列入但 label=caption 的併成 `ImageBlock.caption`；其餘收進 `ImageBlock.innerTexts`，不成為獨立段落。圖內的表格、圖片照一般方式走訪。fixture：`docling/convert-response-p17.json`。
- Office 檔可直接送 docling-serve（2026-11-06 實測 1.38.2）：DOCX 無 `pages`、項目無 `prov`（mapper 歸到第 1 頁）；PPTX 每張投影片一頁且有 `prov`；XLSX 一頁、表格。不需先轉 PDF。
- **OCR（2026-11-06 實測）**：映像只有 RapidOCR PP-OCRv6（簡中為主，`auto` 預設選它）、tesseract 英文、EasyOCR 英文／拉丁；`ocr_lang=zh-Hant` 對所有引擎都失敗。另掛繁中模型實測更差（tesseract chi_tra 44%、EasyOCR ch_tra 6%），RapidOCR 89%（數字 91%）但會出簡體字。結論：保留 RapidOCR，以 `OcrTextNormalizer`（opencc4j 1.14.0，台灣用字）事後轉繁，`占`、`台` 保留原字。只轉 `ScannedPageDetector` 判定的掃描頁（PDFBox 抽不到 20 個以上非空白字元的頁）與圖片檔；有文字層的頁不轉。錯字與數字誤讀不會被修正。比較腳本 `scripts/ocr-benchmark.py`。
- 效能：CPU 版每頁約 25～42 秒；掃描頁開 OCR 約多 35%。預設讀取逾時 15 分鐘；服務端同步等待上限由 deploy 的 `DOCLING_MAX_SYNC_WAIT` 控制，兩者要一起調。
- `partial_success` 時保留已解析內容，`errors[]`（`component_type`、`module_name`、`error_message`、`page_no`，已對照服務的 `/openapi.json` 的 `ErrorItem`）轉成 `UnifiedDoc.issues`（`ParseIssue`）；`failure`／`skipped` 丟 `ParserException`。

## MinerU 要點（依文件，未實測）

- 4.0 V1 API：`POST /v1/tasks` → 輪詢 `status_url` → 取 `result_url`；結果在 `files[]`，找名稱以 `content_list.json` 結尾者。
- content_list：`page_idx` 從 0 起算、`bbox` 為 0..1000、表格為 HTML（`table_body`，以 jsoup 還原 rowspan/colspan）、圖片只給 `img_path`（放 `ImageBlock.sourceRef`）。不含頁面尺寸。
- 頁範圍參數名稱未確認，傳入頁範圍會丟 `ParserException`。

## 測試陷阱

- 驗證 multipart 表單用測試內的 `formField(name, values...)` 自寫 matcher；**不要用** `MockRestRequestMatchers.content().multipartDataContains`，它需要 Tomcat 的 multipart 解析器且不接受重複欄位（List 值）。
- 中文內容在 Git Bash 等 cp950 主控台會顯示成亂碼；判斷文字是否正確請檢查 code point（例如數 `一-鿿` 與 `�`），不要看主控台畫面。
- 改了 core 後若出現「class file for ... not found」，是增量編譯被 IDE 干擾，加 `clean` 重跑。

## 文字層逐列還原（`pdf/TextLayerRows`）

- 只用在不 OCR、直接用文字層的頁（ParseWorker 依 `layout.restore-rows` 開關呼叫）。
- 取段落 bbox 內每個字的 PDFBox 座標重組成列；列多且短才處理，重組字元與引擎文字相似度 < 0.9 則不動。多數列格數一致 → `TableBlock`，否則段落以換行分列（Markdown 輸出硬換行）。
- 已知：USPTO 隱藏文字層本身的 OCR 錯誤（「10/1965」→「10, 1965」、類別碼「A」遺失）無法修正。
