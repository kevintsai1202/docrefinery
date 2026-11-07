"""指標選擇煙霧測試：幾個問題各自解析指標（真實 Jev），採用時再以指標精確值查詢，摘要寫入 logs/indicator-resolve-smoke.txt。

用法（PowerShell 7，專案根目錄，應用程式需在 8090 執行）：
    python scripts/indicator-resolve-smoke.py <專案 id>
"""
import json
import sys
import urllib.request

BASE = "http://localhost:8090/api/v1/projects/"
QUESTIONS = [
    ("女性的勞動力參與率", "manpower"),
    ("非典型工作者有多少人", "manpower"),
    ("勞工對工作的整體滿意程度", None),
    ("家庭平均每戶可支配所得", "family-income"),
    ("移工每月薪資", None),
]


def call(method, path, body=None):
    """呼叫 API，回傳 JSON；中文以 UTF-8 送出。"""
    data = None if body is None else json.dumps(body, ensure_ascii=False).encode("utf-8")
    req = urllib.request.Request(BASE + path, data=data, method=method,
                                 headers={"Content-Type": "application/json; charset=utf-8"})
    with urllib.request.urlopen(req) as r:
        return json.loads(r.read().decode("utf-8"))


def main(project):
    lines = []
    for question, category in QUESTIONS:
        r = call("POST", f"{project}/data/indicators/resolve", {"question": question, "category": category})
        lines.append(f"問題：{question}（種類 {category or '不限'}）→ {'自動採用' if r['autoSelected'] else '請選擇'}：{r['reason']}")
        for s in r["ranked"][:5]:
            c = s["candidate"]
            lines.append(f"    {s['score']:.2f}（字面 {s['overlap']:.2f}） {c['indicator']}｜{c['category']}｜{c['title']}")
        if r["chosen"]:
            q = call("POST", f"{project}/data/query", {"indicators": [r["chosen"]["candidate"]["indicator"]], "limit": 3})
            for f in q["facts"]:
                lines.append(f"    → {f['sourceName']} p{f['pageNo']} {f['dimensions']} {f['period']} = {f['value']} {f['unit']}")
    with open("logs/indicator-resolve-smoke.txt", "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")
    print("已輸出 logs/indicator-resolve-smoke.txt")


if __name__ == "__main__":
    main(sys.argv[1])
