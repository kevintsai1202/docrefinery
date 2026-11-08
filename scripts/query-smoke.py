"""查詢 agent 煙霧測試：提問 → 輪詢執行紀錄直到結束，列出每一步與結果；若被反問，以第一個選項回答再問一次。
結果寫入 logs/query-smoke.md。

用法（PowerShell 7，專案根目錄；應用程式需在 8090 執行）：
    python scripts/query-smoke.py <專案 id> "<問題>" ["<問題2>" ...]
"""
import json
import sys
import time
import urllib.request

BASE = "http://localhost:8090/api/v1"


def call(method, path, body=None):
    data = None if body is None else json.dumps(body, ensure_ascii=False).encode("utf-8")
    req = urllib.request.Request(BASE + path, data=data, method=method, headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=60) as r:
        return json.loads(r.read().decode("utf-8"))


def run(project, question, answers, lines):
    run_id = call("POST", f"/projects/{project}/query", {"question": question, "answers": answers})["runId"]
    start = time.time()
    while True:
        v = call("GET", f"/query-runs/{run_id}")
        if v["run"]["status"] != "RUNNING" or time.time() - start > 300:
            break
        time.sleep(1)
    r = v["run"]
    lines.append(f"## {question}{'（補充 ' + json.dumps(answers, ensure_ascii=False) + '）' if answers else ''}\n")
    lines.append(f"狀態 {r['status']}；類型 {r['questionType']}；策略 {r['strategy']}；{time.time() - start:.1f} 秒\n")
    for s in v["steps"]:
        d = s["detail"]
        d.pop("trace", None)
        lines.append(f"- {s['ordinal']}. {s['label']}［{s['status']}］{json.dumps(d, ensure_ascii=False)[:220]}")
    o = v["outcome"]
    if r["status"] == "FAILED":
        lines.append(f"\n錯誤：{r['error']}\n")
    elif o and o["kind"] == "CLARIFY":
        c = o["clarification"]
        lines.append(f"\n反問：{c['question']} 選項：{'、'.join(c['options'])}\n")
        return {c["key"]: c["options"][0]}
    elif o:
        lines.append(f"\n回答（依據 {o['support']}；送 LLM 約 {o['contextTokens']} token）：\n\n{o['answer']}\n")
        for c in o["citations"]:
            lines.append(f"- 〔{c['n']}〕{c['sourceName']} 第 {c['pageFrom']} 頁 {c['kind']} {c['label'] or ''}")
        lines.append("")
    return None


def main(project, questions):
    lines = ["# 查詢 agent 煙霧測試\n"]
    for q in questions:
        clarified = run(project, q, None, lines)
        if clarified:
            run(project, q, clarified, lines)
    with open("logs/query-smoke.md", "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")
    print("已輸出 logs/query-smoke.md")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2:])
