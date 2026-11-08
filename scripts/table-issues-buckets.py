"""「注意」表格依根因分三類（抽樣盤點用，結果印到畫面）：
1. 跨頁續表：標題有「續」或整表列名空白（表頭在前一頁，屬跨頁表格合併）
2. 摘要建構可修：增減率／比率混入人數、樣本數或標準差套用金額單位、數字被空白拆開
3. 引擎辨識錯字：其餘（OCR 錯字、欄名破碎），依原則 1 不修引擎

用法（PowerShell 7，專案根目錄；docker 的 docrefinery-postgres-1 需執行中）：
    python scripts/table-issues-buckets.py
"""
import json
import re
import subprocess
from collections import Counter

SQL = """SELECT row_to_json(q)::text FROM (SELECT d.source_name s, x.page_no p, coalesce(x.title,'') t,
    x.summary->'highlights' h FROM doc_table x JOIN document d ON d.id = x.document_id
    WHERE x.summary::text LIKE '%注意：%') q"""

RULES = [
    ("1 跨頁續表", lambda t, n: "續" in t or re.search(r"列名.{0,6}(均|全部|皆).{0,4}(空白|缺)", n)),
    ("2 摘要可修", lambda t, n: re.search(r"增減|比率.*(人|元)|樣本|標準差|不同項目|單位.*(混|異常|不同)|[0-9] [0-9] [0-9]", n)),
    ("3 引擎辨識", lambda t, n: True),
]


def main():
    out = subprocess.run(["docker", "exec", "docrefinery-postgres-1", "psql", "-U", "docrefinery", "-d", "docrefinery",
                          "-tAc", SQL], capture_output=True, check=True).stdout.decode("utf-8")
    count = Counter()
    sample = {}
    for line in out.splitlines():
        if not line.strip():
            continue
        r = json.loads(line)
        note = " ".join(h for h in (r["h"] or []) if "注意" in h)
        for name, rule in RULES:
            if rule(r["t"], note):
                count[name] += 1
                sample.setdefault(name, []).append(f'{r["s"]} p{r["p"]}｜{r["t"]}｜{note[:90]}')
                break
    for name, _ in RULES:
        print(f"{name}：{count[name]}")
        for s in sample.get(name, [])[:4]:
            print("   -", s)


if __name__ == "__main__":
    main()
