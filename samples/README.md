# 樣本文件

PDF 本身不進版控（見 `.gitignore`），依下表來源重新下載到 `samples/raw/`。

| 檔名 | 內容 | 來源 | 下載日期 |
| --- | --- | --- | --- |
| `114-manpower-utilization-survey.pdf` | 行政院主計總處《114 年人力運用調查報告》電子書，355 頁，約 15.7 MB | [主計總處統計專區頁面](https://www.stat.gov.tw/News_Content.aspx?n=2798&s=236084)；[PDF 直連](https://ws.dgbas.gov.tw/001/Upload/463/relfile/11091/236084/ebf3c05c-b8ba-4f3e-ae23-42a27322d2fe.pdf) | 2026-11-06 |

下載（PowerShell 7，於專案根目錄）：

```powershell
New-Item -ItemType Directory -Force samples/raw | Out-Null
Invoke-WebRequest -Uri 'https://ws.dgbas.gov.tw/001/Upload/463/relfile/11091/236084/ebf3c05c-b8ba-4f3e-ae23-42a27322d2fe.pdf' `
  -OutFile samples/raw/114-manpower-utilization-survey.pdf
```

## 衍生樣本

- `p16-17.pdf`：從上表報告取第 16–17 頁另存，供 `scripts/m2a-smoke.ps1` 煙霧測試（`ParseFlowLiveTest` 則在測試內自行擷取，不需此檔）。

- `scan-p16.pdf`：第 16 頁轉成 150dpi 純影像 PDF（模擬掃描檔，無文字層），供 OCR 比較與簡轉繁驗證；產生方式見 `scripts/ocr-benchmark.py` 說明（pypdfium2 render）。

- `gov-tables.pdf`：從上表報告取第 16、20、21、26、28、30、31、38、40、90、150、240 頁（摘要表、附表、歷年時間序列表、跨頁表右半、特性別交叉表），以 pypdf 擷取（2026-11-07），供 M3 表格入庫驗收；解析結果存為 `pipeline/src/test/resources/table/gov-tables.json`。

- `US07948369-p1-2.pdf`：`US07948369.pdf`（美國專利，由公司專利部門從海外機構下載後提供，2026-11-06 放入 `samples/raw/`；同批的 US07869853、US07885699、US08030326、US08034926 亦同）的前 2 頁，以 pypdf 擷取（2026-11-07）。

- `US07869853-excerpt.pdf`：`US07869853.pdf`（82 頁）的第 1、2、29、30、55、56、82 頁（首頁、引用文獻、圖式、說明書、請求項），以 pypdf 擷取（2026-11-07），供檢視雙欄專利的解析呈現（`e2e/scripts/viewer-pages.mjs` 逐頁截圖）。內容與政府統計無關，供 `scripts/pipeline-smoke.ps1` 驗證歸到「其他」與待審清單。

## 測試用頁面

| 頁 | 內容 | 用途 |
| --- | --- | --- |
| 16 | 表 1 非典型工作者人數及比率（61 列 × 7 欄，單層欄標題） | adapter 單元測試 fixture（`adapters/src/test/resources/docling/convert-response-p16.json`）與整合測試 |
| 26 | 統計表（中英對照、多層欄標題，49 列 × 11 欄） | 整合測試；多層表頭會有欄位錯置，是 M3 清洗要處理的典型案例 |

## 已知特性

- 文字層為正常 Unicode（pypdf、Docling 皆可正確抽出中文）。若在 Git Bash 等 cp950 主控台印出看到亂碼，是主控台編碼問題，不是檔案問題。
- docling-serve CPU 版每頁約 25～40 秒（本機 2026-11-06 實測）。

## M3 多份報告驗收（`samples/raw/gov/`，2026-11-07 下載）

每份取 6～8 頁統計表另存 `*-excerpt.pdf`（`excerpts.txt` 記錄挑選頁碼），全部上傳到同一個政府統計專案，以 `scripts/m3-table-report.py` 產生驗收報告。

| 摘錄檔 | 報告 | 來源 |
| --- | --- | --- |
| `mol-112-occupation-wage` | 勞動部 職類別薪資調查（112 年 7 月） | https://statdb.mol.gov.tw/html/s3/svy12/1235all.pdf |
| `mol-113-youth-employment` | 勞動部 113 年 15-29 歲青年勞工就業狀況調查 | https://statdb.mol.gov.tw/html/s1/svy13/1311all.pdf |
| `mol-113-gender-labor` | 勞動部 113 年性別勞動統計 | https://statdb.mol.gov.tw/html/woman/113/113年性別勞動統計.pdf |
| `mol-113-disabled-labor` | 勞動部 113 年身心障礙者勞動狀況調查 | https://srda.sinica.edu.tw/file/943a4b6a-6557-4f31-b00e-e7e35ebf5f25 |
| `mol-113-worker-life` | 勞動部 113 年勞工生活及就業狀況調查 | https://srda.sinica.edu.tw/file/4dfd85a7-be12-42d8-8bf0-9847622c6adc |
| `mol-112-worker-life` | 勞動部 112 年勞工生活及就業狀況調查 | https://srda.sinica.edu.tw/file/47523764-80f7-4084-b904-00d024933e89 |
| `mol-113-migrant-worker` | 勞動部 移工管理及運用調查（113 年 6 月） | https://srda.sinica.edu.tw/file/537aa683-fac9-4ba7-a0b5-56c18e00be9d |
| `dgbas-112-family-income` | 主計總處 112 年家庭收支調查報告 | https://srda.sinica.edu.tw/file/8a187054-b360-4d6f-b450-de8a7f493994 |
| `taichung-111-family-income` | 臺中市 111 年家庭收支訪問調查報告 | 臺中市政府主計處（www.dbas.taichung.gov.tw/media/988723） |
| `taichung-112-elderly` | 臺中市 112 年度老人生活狀況及福利需求調查（文字層僅 1 頁，近似掃描檔） | 臺中市政府研考會（rdnet.taichung.gov.tw/media/1024166） |

## 公式與統計符號（`stats-formula/`，2026-11-09 下載）

| 檔案 | 報告 | 來源 | 特性 |
| --- | --- | --- | --- |
| `bsmi-103-satisfaction.pdf` | 經濟部標準檢驗局高雄分局 103 年檢政業務滿意度問卷調查報告書（47 頁） | https://www.bsmi.gov.tw/wSite/public/Data/f1459159909892.pdf | 第 7～8 頁抽樣誤差公式（docling 認出 3 個 formula 區塊但文字為空）；p 值、Cronbach α 與 95% 信賴區間、F／t 檢定表；docling 抽出的中文正確（pypdf 解不出，非亂碼） |
| `bsmi-103-formula-excerpt.pdf` | 上列第 7～8 頁摘錄（3 個公式），公式轉錄實測用 | 同上 | 本機 2026-11-09：3 個全部轉成 LaTeX、驗證通過 |
