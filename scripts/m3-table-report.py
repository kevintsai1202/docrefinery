"""M3 表格入庫驗收報告：列出專案內每份文件的表格入庫結果（表格數、事實數、通過率、分類來源、待審），
以及每份文件未通過驗證的前幾個儲存格，輸出到 logs/m3-report.md。

用法（PowerShell 7，專案根目錄，應用程式需在 8090 執行）：
    python scripts/m3-table-report.py logs/m3-multi-upload.txt
清單檔每行「檔名 文件id ...」（上傳時記錄）。
"""
import json
import sys
import urllib.request
from collections import Counter

BASE = "http://localhost:8090/api/v1"


def get(path):
    """GET 並解析 JSON。"""
    with urllib.request.urlopen(BASE + path) as r:
        return json.loads(r.read().decode("utf-8"))


def main(list_file):
    docs = []
    for line in open(list_file, encoding="utf-8"):
        parts = line.split()
        if len(parts) >= 2:
            docs.append({"sourceName": parts[0], "id": parts[1]})
    out = ["# M3 表格入庫驗收報告", "", "| 文件 | 狀態 | 表格 | 事實 | 通過率 | 規則／Jev／無 | 待審表格 |",
           "| --- | --- | ---: | ---: | ---: | --- | ---: |"]
    detail = []
    total_facts = total_valid = 0
    types = Counter()
    for d in docs:
        doc_id = d.get("id") or d.get("documentId")
        t = get(f"/documents/{doc_id}/tables")
        tables = t["tables"]
        facts = sum(x["factCount"] for x in tables)
        invalid = sum(x["invalidCount"] for x in tables)
        total_facts += facts
        total_valid += facts - invalid
        src = Counter(x["typeSource"] for x in tables)
        types.update(x["tableType"] or "（未分類）" for x in tables)
        rate = f"{(facts - invalid) / facts:.1%}" if facts else "-"
        out.append(f"| {d.get('sourceName')} | {t['status']} | {len(tables)} | {facts} | {rate} | "
                   f"{src['RULE']}／{src['JEV']}／{src['NONE']} | {sum(1 for x in tables if x['needsReview'])} |")
        for x in tables:
            if x["invalidCount"] == 0 and not x["issues"]:
                continue
            bad = [f for f in get(f"/tables/{x['id']}/facts") if not f["valid"]][:3]
            detail.append(f"- {d.get('sourceName')} p{x['pageNo']} {x['title'] or '（無表名）'}："
                          f"{'；'.join(x['issues'])}")
            for f in bad:
                detail.append(f"  - {' / '.join(f['rowLabels'])} × {' / '.join(f['colLabels'])}："
                              f"`{f['raw']}`（{f['issue']}）")
    out += ["", f"合計：事實 {total_facts}，通過 {total_valid}"
            + (f"（{total_valid / total_facts:.1%}）" if total_facts else ""), "",
            "表格類型：" + "、".join(f"{k} {v}" for k, v in types.most_common()), "", "## 驗證問題明細", ""] + detail
    with open("logs/m3-report.md", "w", encoding="utf-8") as f:
        f.write("\n".join(out) + "\n")
    print("已輸出 logs/m3-report.md")


if __name__ == "__main__":
    main(sys.argv[1])
