"""表格重點（highlights）抽樣：列出已產生重點的表，含 Jev 依據分數與是否待審，寫入 logs/table-highlights-sample.md。

用法（PowerShell 7，專案根目錄；本機 docker 的 docrefinery-postgres-1 需執行中）：
    python scripts/table-highlights-sample.py [筆數]
"""
import json
import subprocess
import sys


def main(limit):
    sql = f"""SELECT row_to_json(q)::text FROM (SELECT d.source_name s, x.page_no p, x.title t, x.summary->'highlights' h,
        x.summary->'highlightSupport' sup, x.summary->'highlightNeedsReview' r FROM doc_table x JOIN document d ON d.id = x.document_id
        WHERE x.summary->'highlights' IS NOT NULL ORDER BY (x.summary->>'highlightSupport')::float LIMIT {limit}) q"""
    out = subprocess.run(["docker", "exec", "docrefinery-postgres-1", "psql", "-U", "docrefinery", "-d", "docrefinery",
                          "-tAc", sql], capture_output=True, check=True).stdout.decode("utf-8")
    lines = ["# 表格重點抽樣（依據分數由低到高）\n"]
    for l in out.splitlines():
        if not l.strip():
            continue
        r = json.loads(l)
        lines.append(f"## {r['t']}（{r['s']} 第 {r['p']} 頁）依據 {r['sup']}{'　待審' if r['r'] else ''}\n")
        lines += [f"- {h}" for h in r["h"]] + [""]
    with open("logs/table-highlights-sample.md", "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")
    print("已輸出 logs/table-highlights-sample.md")


if __name__ == "__main__":
    main(int(sys.argv[1]) if len(sys.argv) > 1 else 20)
