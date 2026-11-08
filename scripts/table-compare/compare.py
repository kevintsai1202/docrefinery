"""表格解析方式比較（實驗）：docling（現行）、MinerU（CPU pipeline，只取表格）、LLM 讀文字層轉 JSON。

三種方式的輸出都轉成同一格式（每張表：header 列數 + 二維字串網格），用同一套指標評分：
- 數值格可解析率：資料區（扣表頭列與第一欄）非空格中能解析成數值或缺值記號的比例
- 欄名空白率、列名空白率
- 整列與原文一致%：表格每列的數字依序串起來，能在文字層某一行原樣找到的比例（抓切錯、合併、錯位）
- （輔助）數字在原文%：表格裡的數字（2 位以上）能在 PDF 文字層（去空白、逗號）找到的比例；掃描頁沒有文字層則不算
- 每頁秒數

用法（PowerShell 7，專案根目錄；docling-serve 需執行中）：
    python scripts/table-compare/compare.py docling          # 呼叫 docling-serve，輸出 logs/table-compare/docling.json
    & <mineru venv>\\Scripts\\python scripts/table-compare/compare.py mineru <mineru 執行檔>
    python scripts/table-compare/compare.py text             # 抽各頁文字層（LLM 方式的輸入）
    python scripts/table-compare/compare.py score            # 彙整三種結果，輸出 logs/table-compare/report.md
LLM 方式由 api 的 TableJsonLlmLiveTest 執行（經 LlmGateway），輸出 logs/table-compare/llm.json。
原檔不出境：docling、MinerU 都在本機；LLM 方式只送文字。
"""
import json
import os
import re
import subprocess
import sys
import time
import urllib.request
import uuid

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
OUT = os.path.join(ROOT, "logs", "table-compare")
RAW = os.path.join(ROOT, "samples", "raw")

# 測試頁：已診斷有問題的表格 + 一張正常的對照組（頁碼為該 PDF 的頁碼）
CASES = [
    {"id": "A-雙語表頭", "pdf": "gov/dgbas-112-family-income-excerpt2.pdf", "page": 10},
    {"id": "B-合併列名", "pdf": "gov/mol-112-occupation-wage-excerpt.pdf", "page": 3},
    {"id": "C-年份黏數值", "pdf": "gov-tables.pdf", "page": 6},
    {"id": "D-掃描檔", "pdf": "scan-p16.pdf", "page": 1},
    {"id": "E-對照組", "pdf": "gov/mol-113-youth-employment-excerpt2.pdf", "page": 7},
]

NUM = re.compile(r"-?\d[\d,]*(?:\.\d+)?")
MISSING = re.compile(r"^[-－—…xX*]+$")


def save(name, data):
    os.makedirs(OUT, exist_ok=True)
    with open(os.path.join(OUT, name), "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, indent=1)


def load(name):
    p = os.path.join(OUT, name)
    if not os.path.exists(p):
        return None
    with open(p, encoding="utf-8") as f:
        return json.load(f)


# ---------- docling ----------

def multipart(fields, file_field, filename, content):
    """組 multipart 表單（標準函式庫）。"""
    boundary = uuid.uuid4().hex
    body = b""
    for k, v in fields:
        body += f"--{boundary}\r\nContent-Disposition: form-data; name=\"{k}\"\r\n\r\n{v}\r\n".encode()
    body += (f"--{boundary}\r\nContent-Disposition: form-data; name=\"{file_field}\"; filename=\"{filename}\"\r\n"
             "Content-Type: application/pdf\r\n\r\n").encode() + content + b"\r\n"
    body += f"--{boundary}--\r\n".encode()
    return body, f"multipart/form-data; boundary={boundary}"


def docling_grids(doc):
    """DoclingDocument 的表格 → 網格（以 table_cells 重建，跨格填入每個位置）。"""
    out = []
    for t in doc.get("tables", []):
        d = t["data"]
        g = [[""] * d["num_cols"] for _ in range(d["num_rows"])]
        header = set()
        for c in d["table_cells"]:
            for r in range(c["start_row_offset_idx"], c["end_row_offset_idx"]):
                for k in range(c["start_col_offset_idx"], c["end_col_offset_idx"]):
                    g[r][k] = c.get("text", "")
            if c.get("column_header"):
                header.add(c["start_row_offset_idx"])
        out.append({"header": len(header) if header else 1, "grid": g})
    return out


def run_docling():
    base = os.environ.get("DOCLING_URL", "http://localhost:5001")
    results = {}
    for case in CASES:
        with open(os.path.join(RAW, case["pdf"]), "rb") as f:
            content = f.read()
        p = case["page"]
        # 與正式流程相同的表格模式；關掉圖片分類，計時只算版面與表格
        ocr = "true" if case["id"].startswith("D") else "false"
        fields = [("to_formats", "json"), ("table_mode", "accurate"), ("do_ocr", ocr),
                  ("do_picture_classification", "false"), ("image_export_mode", "placeholder"),
                  ("page_range", str(p)), ("page_range", str(p))]
        body, ctype = multipart(fields, "files", os.path.basename(case["pdf"]), content)
        req = urllib.request.Request(base + "/v1/convert/file", data=body, headers={"Content-Type": ctype})
        start = time.time()
        with urllib.request.urlopen(req, timeout=900) as r:
            resp = json.loads(r.read().decode("utf-8"))
        secs = time.time() - start
        doc = resp["document"]["json_content"]
        results[case["id"]] = {"seconds": round(secs, 1), "tables": docling_grids(doc)}
        print(f"docling {case['id']}: {secs:.1f}s, {len(results[case['id']]['tables'])} 張表")
    save("docling.json", results)


# ---------- MinerU ----------

def html_grid(html):
    """MinerU 的表格 HTML → 網格（處理 rowspan／colspan）。"""
    from html.parser import HTMLParser

    class P(HTMLParser):
        def __init__(self):
            super().__init__()
            self.rows, self.cur, self.cell, self.span = [], None, None, (1, 1)
            self.header_rows = 0
            self.th = False

        def handle_starttag(self, tag, attrs):
            a = dict(attrs)
            if tag == "tr":
                self.cur = []
                self.th = False
            elif tag in ("td", "th"):
                self.cell = []
                self.span = (int(a.get("rowspan", 1) or 1), int(a.get("colspan", 1) or 1))
                self.th |= tag == "th"

        def handle_endtag(self, tag):
            if tag in ("td", "th") and self.cur is not None:
                self.cur.append(("".join(self.cell).strip(), self.span))
                self.cell = None
            elif tag == "tr" and self.cur is not None:
                self.rows.append(self.cur)
                if self.th:
                    self.header_rows += 1
                self.cur = None

        def handle_data(self, data):
            if self.cell is not None:
                self.cell.append(data)

    p = P()
    p.feed(html)
    grid, pending = [], {}
    for r, row in enumerate(p.rows):
        line, c = [], 0
        cells = list(row)
        while cells or (r, c) in pending:
            if (r, c) in pending:
                line.append(pending.pop((r, c)))
                c += 1
                continue
            text, (rs, cs) = cells.pop(0)
            for k in range(cs):
                line.append(text)
                for dr in range(1, rs):
                    pending[(r + dr, c + k)] = text
            c += cs
        grid.append(line)
    width = max((len(x) for x in grid), default=0)
    grid = [x + [""] * (width - len(x)) for x in grid]
    return {"header": max(1, p.header_rows), "grid": grid}


def md_grid(md):
    """MinerU 的 Markdown 表格 → 網格；表頭列數＝開頭連續「第一欄以外沒有數值」的列數。"""
    rows = []
    for line in md.splitlines():
        line = line.strip()
        if not line.startswith("|") or re.fullmatch(r"\|[\s\-:|]+\|?", line):
            continue
        rows.append([c.strip() for c in line.strip("|").split("|")])
    width = max((len(r) for r in rows), default=0)
    rows = [r + [""] * (width - len(r)) for r in rows]
    header = 0
    for r in rows:
        if any(re.search(r"\d", c) and re.fullmatch(r"[-－+\d.,\s%]+", c) for c in r[1:]):
            break
        header += 1
    return {"header": max(1, header), "grid": rows}


def rescore_mineru():
    """不重跑 MinerU，只從既有 zip 重新解析表格（解析邏輯修正後用）。"""
    import zipfile
    res = load("mineru.json")
    for case in CASES:
        work = os.path.join(OUT, "mineru", case["id"])
        tables = []
        for fn in os.listdir(work):
            if fn.endswith(".zip"):
                with zipfile.ZipFile(os.path.join(work, fn)) as z:
                    data = json.loads(z.read("structured_content.json").decode("utf-8"))
                for page in data.get("pages", []):
                    for item in page.get("blocks", []):
                        if item.get("type") == "table" and item.get("content"):
                            c = item["content"]
                            tables.append(html_grid(c) if c.lstrip().startswith("<table") else md_grid(c))
        res[case["id"]]["tables"] = tables
    save("mineru.json", res)


def run_mineru(exe):
    """以 mineru-kit（本機、CPU、basic 檔位）解析單頁，只取表格。不加 --remote：檔案不送出本機。"""
    import zipfile
    env = dict(os.environ, MINERU_TELEMETRY_DISABLED="1", PYTHONIOENCODING="utf-8")
    results = {}
    for case in CASES:
        work = os.path.join(OUT, "mineru", case["id"])
        os.makedirs(work, exist_ok=True)
        cmd = [exe, "parse", os.path.join(RAW, case["pdf"]), "-o", work, "-p", str(case["page"]), "-f", "zip",
               "--tier", "basic", "--ocr-mode", "ocr" if case["id"].startswith("D") else "txt", "-v"]
        start = time.time()
        proc = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace", env=env)
        secs = time.time() - start
        # 模型推論本身的耗時（不含啟動與載入模型）
        m = re.search(r"model_list infer finished.*?cost=([\d.]+)s", proc.stdout + proc.stderr)
        tables = []
        for fn in os.listdir(work):
            if fn.endswith(".zip"):
                with zipfile.ZipFile(os.path.join(work, fn)) as z:
                    data = json.loads(z.read("structured_content.json").decode("utf-8"))
                for page in data.get("pages", []):
                    for item in page.get("blocks", page.get("items", [])) if isinstance(page, dict) else []:
                        if item.get("type") == "table" and item.get("content"):
                            c = item["content"]
                            # 有合併格的表 MinerU 輸出 HTML，其餘輸出 Markdown
                            tables.append(html_grid(c) if c.lstrip().startswith("<table") else md_grid(c))
        results[case["id"]] = {"seconds": round(secs, 1), "inferSeconds": float(m.group(1)) if m else None,
                               "tables": tables, "error": None if proc.returncode == 0 else proc.stderr[-500:]}
        print(f"mineru {case['id']}: {secs:.1f}s（推論 {results[case['id']]['inferSeconds']}s）, "
              f"{len(tables)} 張表, rc={proc.returncode}")
    save("mineru.json", results)


# ---------- 表格截圖（LLM 看圖實驗；使用者 2026-11-08 核可只送這 5 張） ----------

# docling 偵測的表格範圍（doc_table.bbox，0..1、左上原點），上方多留一些放表名與單位
BBOX = {
    "A-雙語表頭": (0.084, 0.155, 0.912, 0.835),
    "B-合併列名": (0.113, 0.118, 0.887, 0.858),
    "C-年份黏數值": (0.110, 0.127, 0.889, 0.911),
    "D-掃描檔": (0.071, 0.106, 0.930, 0.892),
    "E-對照組": (0.083, 0.115, 0.903, 0.902),
}


def run_crop():
    """以 pypdfium2 在本機轉圖、裁出表格；長邊不超過 1568 px（Jev／多數模型上限），存 PNG。"""
    import pypdfium2 as pdfium
    os.makedirs(os.path.join(OUT, "img"), exist_ok=True)
    for case in CASES:
        page = pdfium.PdfDocument(os.path.join(RAW, case["pdf"]))[case["page"] - 1]
        img = page.render(scale=3).to_pil()
        w, h = img.size
        x0, y0, x1, y1 = BBOX[case["id"]]
        pad = 0.02
        box = (int(max(0, x0 - pad) * w), int(max(0, y0 - 0.05) * h), int(min(1, x1 + pad) * w),
               int(min(1, y1 + pad) * h))
        crop = img.crop(box)
        scale = min(1.0, 1568 / max(crop.size))
        if scale < 1:
            crop = crop.resize((int(crop.size[0] * scale), int(crop.size[1] * scale)))
        crop.save(os.path.join(OUT, "img", case["id"] + ".png"))
        print(case["id"], crop.size)


# ---------- 文字層 ----------

def run_text():
    """抽各頁文字層（LLM 方式的輸入、評分的原文）。掃描頁沒有文字層，改用 docling OCR 結果的文字。"""
    import pypdfium2 as pdfium
    texts = {}
    for case in CASES:
        pdf = pdfium.PdfDocument(os.path.join(RAW, case["pdf"]))
        page = pdf[case["page"] - 1]
        texts[case["id"]] = page.get_textpage().get_text_range()
    save("text.json", texts)
    print({k: len(v) for k, v in texts.items()})


# ---------- 評分 ----------

def nums(s):
    return [n.replace(",", "") for n in NUM.findall(s or "")]


def score_tables(tables, text):
    data_cells = parsed = 0
    cols_blank = cols = rows_blank = rows = 0
    got = []
    # 逐列比對：文字層每行的數字（去空白、逗號）串成一串；表格一列的數字依序串起來，須是某一行的子字串
    lines = [re.sub(r"[^\d.\-]", "", ln) for ln in (text or "").splitlines()]
    lines = [ln for ln in lines if ln]
    row_checked = row_ok = 0
    for t in tables:
        g, h = t["grid"], t["header"]
        if not g:
            continue
        width = len(g[0])
        for c in range(1, width):
            cols += 1
            if not any((g[r][c] or "").strip() for r in range(min(h, len(g)))):
                cols_blank += 1
        for r in range(h, len(g)):
            rows += 1
            if not (g[r][0] or "").strip():
                rows_blank += 1
            for c in range(1, width):
                v = (g[r][c] or "").strip()
                if not v:
                    continue
                data_cells += 1
                compact = v.replace(" ", "")
                if MISSING.match(compact) or re.fullmatch(r"[-－+]?[\d,]*\.?\d+%?", compact):
                    parsed += 1
                got.extend(nums(v))
            seq = "".join(re.sub(r"[^\d.\-]", "", (g[r][c] or "")) for c in range(1, width))
            if lines and len(seq.replace(".", "").replace("-", "")) >= 4:
                row_checked += 1
                if any(seq in ln for ln in lines):
                    row_ok += 1
    # 文字層的千分位常是空白（「6 488」），且相鄰數字也以空白分隔，無法逐一切開；
    # 改以「去掉空白與逗號後的整頁文字」做子字串比對：表格裡的數字在原文找得到就算正確
    compact = re.sub(r"[\s,]", "", text) if text else ""
    checkable = [n for n in got if len(n.lstrip("-").replace(".", "")) >= 2]
    correct = sum(1 for n in checkable if n.lstrip("-") in compact) if compact else None
    pct = lambda a, b: None if b in (0, None) or a is None else round(100 * a / b, 1)
    return {"tables": len(tables), "dataCells": data_cells, "parseRate": pct(parsed, data_cells),
            "blankHeader": pct(cols_blank, cols), "blankRowLabel": pct(rows_blank, rows),
            "numCorrect": pct(correct, len(checkable)), "numbers": len(got),
            "rowExact": pct(row_ok, row_checked) if lines else None, "rowsChecked": row_checked}


def run_score():
    text = load("text.json") or {}
    methods = [(n, load(f)) for n, f in (("docling", "docling.json"), ("MinerU", "mineru.json"),
                                         ("LLM", "llm.json"), ("LLM 看圖", "llm-image.json"))]
    # 推理強度比較（TableJsonLlmLiveTest.compareReasoningEfforts 的輸出）
    for effort in ("minimal", "low", "medium", "high"):
        for kind, label in (("text", "讀文字"), ("image", "看圖")):
            res = load(f"llm-{kind}-{effort}.json")
            if res:
                methods.append((f"{label}-{effort}", res))
    lines = ["# 表格解析方式比較（實驗結果）", "",
             "| 頁 | 方式 | 表數 | 資料格 | 數值可解析% | 欄名空白% | 列名空白% | 數字個數 | 整列與原文一致% | 秒 |",
             "|---|---|---|---|---|---|---|---|---|---|"]
    for case in CASES:
        # 掃描頁沒有文字層：改用同一張表的數位版（p16-17.pdf 第 1 頁）文字層當原文
        t = text.get(case["id"])
        if case["id"].startswith("D"):
            ref = os.path.join(OUT, "text-D-digital.txt")
            t = open(ref, encoding="utf-8").read() if os.path.exists(ref) else None
        for name, res in methods:
            if not res or case["id"] not in res:
                continue
            r = res[case["id"]]
            s = score_tables(r["tables"], t)
            fmt = lambda v: "—" if v is None else v
            lines.append(f"| {case['id']} | {name} | {s['tables']} | {s['dataCells']} | {fmt(s['parseRate'])} | "
                         f"{fmt(s['blankHeader'])} | {fmt(s['blankRowLabel'])} | {s['numbers']} | "
                         f"{fmt(s['rowExact'])}（{s['rowsChecked']} 列） | {r['seconds']} |")
    with open(os.path.join(OUT, "report.md"), "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")
    print("\n".join(lines))


if __name__ == "__main__":
    cmd = sys.argv[1]
    if cmd == "docling":
        run_docling()
    elif cmd == "mineru":
        run_mineru(sys.argv[2])
    elif cmd == "mineru-rescore":
        rescore_mineru()
    elif cmd == "crop":
        run_crop()
    elif cmd == "text":
        run_text()
    elif cmd == "score":
        run_score()
