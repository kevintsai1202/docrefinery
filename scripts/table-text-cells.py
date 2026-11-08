"""表格文字格盤點：讀取 parsed_document 的 UnifiedDoc，對每張表格統計資料區（扣除第一列與第一欄）中
數值格、文字格、空格的比例，依文字格比例分類（數值表／混合表／文字表），寫入 logs/table-text-cells.md。

用法（PowerShell 7，專案根目錄；本機 docker 的 docrefinery-postgres-1 需執行中）：
    python scripts/table-text-cells.py
"""
import json
import re
import subprocess

NUM = re.compile(r"^[\s(（]*[-－–+]?[\d,，.]+%?[)）]?\s*$")
MISSING = {"", "-", "－", "—", "…", "...", "x", "X", "*", "nil", "NA", "n.a."}


def query(sql):
    out = subprocess.run(["docker", "exec", "docrefinery-postgres-1", "psql", "-U", "docrefinery", "-d", "docrefinery",
                          "-tAc", sql], capture_output=True, check=True)
    return [l for l in out.stdout.decode("utf-8").splitlines() if l.strip()]


def main():
    rows = query("""SELECT json_build_object('id', p.id, 'name', p.source_name, 'content', p.content)::text
                    FROM parsed_document p WHERE p.index_status = 'INDEXED'""")
    tables = []
    for line in rows:
        d = json.loads(line)
        doc = d["content"] if isinstance(d["content"], dict) else json.loads(d["content"])
        for page in doc.get("pages", []):
            for b in page.get("blocks", []):
                if b.get("type") != "table" and "cells" not in b:
                    continue
                cells = b.get("cells") or []
                num = text = empty = 0
                samples = []
                for c in cells:
                    if c.get("columnHeader") or c.get("rowHeader") or c.get("row", 0) == 0 or c.get("col", 0) == 0:
                        continue
                    t = (c.get("text") or "").strip()
                    if t in MISSING:
                        empty += 1
                    elif NUM.match(t):
                        num += 1
                    else:
                        text += 1
                        if len(samples) < 3:
                            samples.append(t[:30])
                total = num + text
                if total == 0:
                    continue
                ratio = text / total
                kind = "數值表" if ratio < 0.1 else ("混合表" if ratio < 0.6 else "文字表")
                tables.append((kind, ratio, d["name"], page.get("pageNo"), b.get("caption") or "", num, text, samples))
    lines = ["# 表格文字格盤點\n", "| 分類 | 張數 |", "|---|---|"]
    for k in ("數值表", "混合表", "文字表"):
        lines.append(f"| {k} | {sum(1 for t in tables if t[0] == k)} |")
    lines += ["", "## 混合表與文字表\n", "| 分類 | 文字比例 | 文件 | 頁 | 表名 | 數值格 | 文字格 | 文字格樣本 |", "|---|---|---|---|---|---|---|---|"]
    for t in sorted(tables, key=lambda x: -x[1]):
        if t[0] != "數值表":
            lines.append(f"| {t[0]} | {t[1]:.0%} | {t[2]} | {t[3]} | {t[4][:40]} | {t[5]} | {t[6]} | {'／'.join(t[7])} |")
    with open("logs/table-text-cells.md", "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")
    print("已輸出 logs/table-text-cells.md")


if __name__ == "__main__":
    main()
