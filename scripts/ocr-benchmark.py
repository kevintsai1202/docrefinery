"""
OCR 設定比較：把同一份掃描檔以不同 OCR 引擎／語言送 docling-serve，和原文字層比對正確率。

用法（PowerShell 7，於專案根目錄；docling-serve 需執行中）：
  python scripts/ocr-benchmark.py --scan <掃描檔.pdf> --reference adapters/src/test/resources/docling/convert-response-p16.json
輸出：logs/ocr-benchmark.md（表格）與 logs/ocr-benchmark/*.json（各設定原始回應）。

指標：
  - 儲存格完全相同率：OCR 表格儲存格文字集合與原文字層的交集比例
  - 數字儲存格正確率：原文中純數字的儲存格，在 OCR 結果中出現的比例（統計資料最重要）
  - 簡體字數：常見簡繁差異字在 OCR 結果中以簡體出現的次數
"""
import argparse
import json
import os
import re
import subprocess
import sys
import time

# 待比較的設定：(名稱, ocr_preset, ocr_lang 清單)
# 2026-11-06 實測（docling-serve-cpu 1.38.2，掃描版第 16 頁）：
#   auto（RapidOCR PP-OCRv6）儲存格 89%、數字 91%，但有簡體字；
#   ocr_lang=zh-Hant 對所有引擎都失敗（映像未附繁中模型）；
#   tesseract 需另掛 tessdata_best chi_tra 並用 ocr_lang=chi_tra：44%；
#   easyocr 需另放 chinese.pth（zh_tra_g1）並用 ocr_lang=ch_tra,en：6%、166 秒。
# 後兩者需先把模型放進容器，否則會失敗。
CONFIGS = [
    ("auto（目前預設，RapidOCR）", "auto", []),
    ("tesseract + chi_tra（需模型）", "tesseract", ["chi_tra"]),
    ("easyocr + ch_tra,en（需模型）", "easyocr", ["ch_tra", "en"]),
]

# 常見簡繁差異字（簡體）
SIMPLIFIED = "别业龄总数时间临劳动计类从况统济资产经农发区县实务报项万亿"

NUMERIC = re.compile(r"^-?[\d ,.]+$")


def cells_of(response):
    """取出所有表格儲存格文字。"""
    doc = response.get("document", {}).get("json_content") or {}
    return [c.get("text", "") for t in doc.get("tables", []) for c in t["data"]["table_cells"]]


def convert(scan, preset, langs, base_url):
    """送 docling-serve，回傳 (回應, 耗時秒)。"""
    cmd = ["curl", "-s", "-m", "900", "-X", "POST", f"{base_url}/v1/convert/file",
           "-F", f"files=@{scan};type=application/pdf", "-F", "to_formats=json",
           "-F", "image_export_mode=placeholder", "-F", "do_ocr=true", "-F", f"ocr_preset={preset}"]
    for lang in langs:
        cmd += ["-F", f"ocr_lang={lang}"]
    start = time.time()
    out = subprocess.run(cmd, capture_output=True, check=True).stdout
    return json.loads(out.decode("utf-8")), time.time() - start


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--scan", required=True, help="掃描檔（純影像 PDF）")
    ap.add_argument("--reference", required=True, help="同一頁有文字層時的 docling 回應（正解）")
    ap.add_argument("--base-url", default="http://localhost:5001")
    ap.add_argument("--out", default="logs/ocr-benchmark.md")
    args = ap.parse_args()

    ref = cells_of(json.load(open(args.reference, encoding="utf-8")))
    ref_set = {c for c in ref if c.strip()}
    ref_numeric = {c for c in ref_set if NUMERIC.match(c)}
    raw_dir = os.path.join(os.path.dirname(args.out), "ocr-benchmark")
    os.makedirs(raw_dir, exist_ok=True)

    rows = []
    for name, preset, langs in CONFIGS:
        try:
            resp, secs = convert(args.scan, preset, langs, args.base_url)
        except Exception as e:  # 單一設定失敗不影響其他
            rows.append(f"| {name} | 失敗：{e} | | | | | |")
            continue
        safe = re.sub(r"[^A-Za-z0-9]+", "_", f"{preset}_{'_'.join(langs) or 'default'}")
        json.dump(resp, open(os.path.join(raw_dir, safe + ".json"), "w", encoding="utf-8"), ensure_ascii=False)
        cells = cells_of(resp)
        got = {c for c in cells if c.strip()}
        same = len(got & ref_set)
        num_ok = len(got & ref_numeric)
        simp = sum("".join(cells).count(ch) for ch in SIMPLIFIED)
        status = resp.get("status")
        errs = "；".join(e.get("error_message", "")[:60] for e in resp.get("errors", []))
        rows.append(f"| {name} | {status}{('（' + errs + '）') if errs else ''} | {secs:.1f}s | {len(cells)} | "
                    f"{same}/{len(ref_set)}（{same / max(1, len(ref_set)):.0%}） | "
                    f"{num_ok}/{len(ref_numeric)}（{num_ok / max(1, len(ref_numeric)):.0%}） | {simp} |")
        print(rows[-1], flush=True)

    with open(args.out, "w", encoding="utf-8") as f:
        f.write("# OCR 設定比較\n\n")
        f.write(f"掃描檔：`{args.scan}`；正解：`{args.reference}`；docling：{args.base_url}\n\n")
        f.write("| 設定 | 狀態 | 耗時 | 儲存格數 | 儲存格完全相同 | 數字儲存格正確 | 簡體字數 |\n")
        f.write("| --- | --- | --- | --- | --- | --- | --- |\n")
        f.write("\n".join(rows) + "\n")
    print(f"已輸出 {args.out}")


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    main()
