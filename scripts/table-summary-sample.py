"""表格摘要 JSON 抽樣：把指定專案幾張表的摘要整理成好讀的 Markdown，寫入 logs/table-summary-sample.md，方便對照原表。

用法（PowerShell 7，專案根目錄；本機 docker 的 docrefinery-postgres-1 需執行中）：
    python scripts/table-summary-sample.py <專案 id> "<標題關鍵字1>" "<標題關鍵字2>" ...
"""
import json
import subprocess
import sys


def query(sql):
    """以 psql 查詢，回傳每列一個字串（UTF-8）。"""
    out = subprocess.run(["docker", "exec", "docrefinery-postgres-1", "psql", "-U", "docrefinery", "-d", "docrefinery",
                          "-tAc", sql], capture_output=True, check=True)
    return [line for line in out.stdout.decode("utf-8").splitlines() if line.strip()]


def main(project, keywords):
    lines = ["# 表格摘要抽樣\n"]
    for kw in keywords:
        rows = query(f"""SELECT json_build_object('doc', d.source_name, 'page', x.page_no, 'summary', x.summary)::text
            FROM doc_table x JOIN document d ON d.id = x.document_id
            WHERE d.project_id = '{project}' AND x.title LIKE '%{kw.replace("'", "''")}%' AND x.summary IS NOT NULL
            ORDER BY x.fact_count DESC LIMIT 1""")
        if not rows:
            lines.append(f"## （找不到：{kw}）\n")
            continue
        r = json.loads(rows[0])
        s = r["summary"]
        lines.append(f"## {s['title']}（{r['doc']} 第 {r['page']} 頁）\n")
        lines.append(f"單位 {s.get('unit')}；期間 {s['periods']}；{s['rows']} 列 × {s['cols']} 欄；"
                     f"有效 {s['validFacts']} 格、無效 {s['invalidFacts']} 格；列分組 {s['rowGroups']}\n")
        for c in s["columns"][:8]:
            t = c.get("total")
            total = f"總計（{t['label']}）{t['value']}" if t else "無總計列"
            lines.append(f"- 欄 {c['col']}「{c['label']}」{c.get('period', '')}：{total}")
            for g in c["groups"][:4]:
                lines.append(f"  - {g.get('group', '（不分組）')}：最高 {g['max']['label']} {g['max']['value']}，"
                             f"最低 {g['min']['label']} {g['min']['value']}（{g['count']} 組）")
        if len(s["columns"]) > 8:
            lines.append(f"- …其餘 {len(s['columns']) - 8} 欄")
        lines.append("")
    with open("logs/table-summary-sample.md", "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")
    print("已輸出 logs/table-summary-sample.md")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2:])
