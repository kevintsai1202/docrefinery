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
