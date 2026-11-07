"""
docling-serve 參數比較：同一份 PDF 的指定頁，用不同選項轉成 Markdown，比較閱讀順序與內容是否完整。
用途：找出雙欄（專利、期刊）掃描檔的最佳設定。輸出到 logs/docling-variants/<變體>.md，並印出檢查結果。

用法（PowerShell 7，專案根目錄；docling-serve 需執行中）：
  python scripts/docling-variants.py samples/raw/US07869853-excerpt.pdf 5 5
"""
import json
import os
import subprocess
import sys
import time

BASE = os.environ.get('DOCLING_URL', 'http://localhost:5001')

# 變體：名稱 → 額外表單欄位（目前 adapter 送 do_ocr=true、table_mode=accurate）
VARIANTS = {
    'current-ocr': {'do_ocr': 'true'},
    'textlayer-no-ocr': {'do_ocr': 'false'},
    'force-ocr': {'do_ocr': 'true', 'force_ocr': 'true'},
    'textlayer-pypdfium2': {'do_ocr': 'false', 'pdf_backend': 'pypdfium2'},
}

# 檢查點：雙欄專利第 55 頁（摘錄第 5 頁）左欄「RELATED APPLICATIONS」下的內文要接續出現，
# 且不得出現左右欄交錯拼接的句子
MUST_CONTAIN = ['This application is a continuation', 'FIELD OF THE INVENTION']
MUST_NOT_CONTAIN = ['relates to methods and The monitoring']


def run(pdf, first, last, name, fields):
    args = ['curl', '-s', '-X', 'POST', f'{BASE}/v1/convert/file', '-F', f'files=@{pdf};type=application/pdf',
            '-F', 'to_formats=md', '-F', 'image_export_mode=placeholder', '-F', 'table_mode=accurate',
            '-F', f'page_range={first}', '-F', f'page_range={last}']
    for k, v in fields.items():
        args += ['-F', f'{k}={v}']
    t = time.time()
    out = subprocess.run(args, capture_output=True, timeout=900).stdout
    secs = time.time() - t
    body = json.loads(out)
    md = (body.get('document') or {}).get('md_content') or ''
    os.makedirs('logs/docling-variants', exist_ok=True)
    with open(f'logs/docling-variants/{name}.md', 'w', encoding='utf-8') as f:
        f.write(md)
    ok = [s for s in MUST_CONTAIN if s in md]
    bad = [s for s in MUST_NOT_CONTAIN if s in md]
    print(f'{name:22s} {secs:6.1f}s  字數 {len(md):6d}  命中 {len(ok)}/{len(MUST_CONTAIN)}  交錯 {len(bad)}  '
          f'狀態 {body.get("status")}')


if __name__ == '__main__':
    pdf, first, last = sys.argv[1], sys.argv[2], sys.argv[3]
    only = sys.argv[4].split(',') if len(sys.argv) > 4 else list(VARIANTS)
    for name in only:
        run(pdf, first, last, name, VARIANTS[name])
