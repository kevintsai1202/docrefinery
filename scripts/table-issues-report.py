"""表格抽取問題盤點：彙整表格重點中 LLM 標記的「注意：…」，依關鍵字粗分問題類型，寫入 logs/table-issues.md。

用法（PowerShell 7，專案根目錄；本機 docker 的 docrefinery-postgres-1 需執行中）：
    python scripts/table-issues-report.py
"""
import json
import re
import subprocess
from collections import Counter, defaultdict

# 問題類型 → 判斷關鍵字（依序比對，一條注意可屬多類）
KINDS = {
    "年份或編號黏進數值": r"黏|年份.*數值|混入年份|分位編號|編號",
    "欄名／列名破碎或缺漏": r"破碎|缺漏|黏連|不完整|片段|空白",
    "OCR 錯字": r"錯字|誤植|辨識",
    "數值異常（過大、與總計不符）": r"異常|不符|過大|明顯",
    "中英文混雜": r"中英|英文",
    "單位或期間不明": r"單位|期間",
    "無效格過多": r"無效",
}


def main():
    sql = """SELECT row_to_json(q)::text FROM (SELECT d.source_name s, x.page_no p, x.title t,
        x.summary->'highlights' h FROM doc_table x JOIN document d ON d.id = x.document_id
        WHERE x.summary::text LIKE '%注意：%') q"""
    out = subprocess.run(["docker", "exec", "docrefinery-postgres-1", "psql", "-U", "docrefinery", "-d", "docrefinery",
                          "-tAc", sql], capture_output=True, check=True).stdout.decode("utf-8")
    count = Counter()
    examples = defaultdict(list)
    total = 0
    for l in out.splitlines():
        if not l.strip():
            continue
        r = json.loads(l)
        notes = [h for h in r["h"] if h.startswith("注意")]
        total += 1
        for n in notes:
            hit = [k for k, p in KINDS.items() if re.search(p, n)] or ["其他"]
            for k in hit:
                count[k] += 1
                if len(examples[k]) < 6:
                    examples[k].append(f"{r['s']} p{r['p']}｜{r['t'] or '（無表名）'}｜{n[:160]}")
    lines = [f"# 表格抽取問題盤點（{total} 張表有「注意」）\n", "| 類型 | 次數 |", "|---|---|"]
    lines += [f"| {k} | {v} |" for k, v in count.most_common()]
    for k, _ in count.most_common():
        lines += ["", f"## {k}\n"] + [f"- {e}" for e in examples[k]]
    with open("logs/table-issues.md", "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")
    print("已輸出 logs/table-issues.md")


if __name__ == "__main__":
    main()
