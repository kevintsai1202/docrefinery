"""查詢 agent 端到端評測：每題提問 → 輪詢執行紀錄 → 遇反問依題目設定自動回答（最多 3 輪）→ 評分。

題目：scripts/retrieval-gold.json（24 題，有標準答案）＋ scripts/query-gold-extra.json（反問、趨勢、跨文件）。
評分：
- 答對：回答文字包含每個要點的任一寫法（去空白比對）
- 反問：實際問到的條件與題目預期是否相同（extra 題才有預期）
- 依據（Jev 檢查回答有原文依據的程度）、送 LLM 的 token、耗時、步驟數、策略
沒有設定自動回答的條件：期間答「最新一期」、其他維度答第一個選項。

用法（PowerShell 7，專案根目錄；應用程式需在 8090 執行）：
    python scripts/query-eval.py <專案 id> [標籤] [--strategy 名稱] [--only-extra]
結果附加到 logs/query-eval.md（每次執行一節），明細寫 logs/query-eval-<標籤>.json。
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


def norm(s):
    return "".join((s or "").split())


def ask(project, question, answers, strategy):
    """提問一次，回傳執行紀錄（結束或逾時）。"""
    body = {"question": question, "answers": answers or None}
    if strategy:
        body["strategy"] = strategy
    run_id = call("POST", f"/projects/{project}/query", body)["runId"]
    start = time.time()
    while True:
        v = call("GET", f"/query-runs/{run_id}")
        if v["run"]["status"] != "RUNNING" or time.time() - start > 300:
            return v, time.time() - start
        time.sleep(1)


def evaluate(project, g, strategy):
    project = g.get("project", project)  # 個別題目可指定專案（例如有縣市資料的專案）
    answers, asked, secs, steps = {}, [], 0.0, 0
    for _ in range(3):
        v, s = ask(project, g["q"], answers, strategy)
        secs += s
        steps += len(v["steps"])
        o = v.get("outcome")
        if v["run"]["status"] == "FAILED" or not o:
            return {"q": g["q"], "status": "FAILED", "error": v["run"].get("error"), "asked": asked, "seconds": secs}
        if o["kind"] != "CLARIFY":
            hit = [any(norm(a) in norm(o["answer"]) for a in alts) for alts in g.get("answers", [])]
            return {"q": g["q"], "status": "ANSWERED", "correct": all(hit), "points": sum(hit), "total": len(hit),
                    "support": o.get("support"), "tokens": o.get("contextTokens"), "citations": len(o["citations"]),
                    "strategy": v["run"].get("strategy"), "type": v["run"].get("questionType"), "asked": asked,
                    "seconds": round(secs, 1), "steps": steps, "answer": o["answer"], "auto": answers}
        c = o["clarification"]
        asked.append(c["key"])
        auto = g.get("auto", {})
        answers = dict(answers)
        answers[c["key"]] = auto.get(c["key"], "最新一期" if c["key"] == "period" else c["options"][0])
    return {"q": g["q"], "status": "TOO_MANY_CLARIFY", "asked": asked, "seconds": secs}


def main(argv):
    project = argv[0]
    label = argv[1] if len(argv) > 1 and not argv[1].startswith("--") else "default"
    strategy = argv[argv.index("--strategy") + 1] if "--strategy" in argv else None
    gold = [] if "--only-extra" in argv else json.load(open("scripts/retrieval-gold.json", encoding="utf-8"))
    gold += json.load(open("scripts/query-gold-extra.json", encoding="utf-8"))
    rows = []
    for i, g in enumerate(gold, 1):
        r = evaluate(project, g, strategy)
        r["expectClarify"] = g.get("clarify")
        r["note"] = g.get("note")
        rows.append(r)
        print(f"{i}/{len(gold)} {r['status']} {r.get('correct')} {r.get('seconds')}s", flush=True)
    json.dump(rows, open(f"logs/query-eval-{label}.json", "w", encoding="utf-8"), ensure_ascii=False, indent=1)

    answered = [r for r in rows if r["status"] == "ANSWERED"]
    graded = [r for r in answered if r["total"] > 0]
    clar = [r for r in rows if r["expectClarify"] is not None]
    avg = lambda xs: round(sum(xs) / len(xs), 2) if xs else None
    lines = [f"\n## {label}（{time.strftime('%Y-%m-%d %H:%M')}{'，策略 ' + strategy if strategy else ''}）\n",
             "| 指標 | 值 |", "|---|---|",
             f"| 題數 | {len(rows)}（回答 {len(answered)}、失敗 {len(rows) - len(answered)}） |",
             f"| 整題答對 | {sum(r['correct'] for r in graded)}/{len(graded)} |",
             f"| 要點答對 | {sum(r['points'] for r in graded)}/{sum(r['total'] for r in graded)} |",
             f"| 反問符合預期 | {sum(r['asked'] == r['expectClarify'] for r in clar)}/{len(clar)} |",
             f"| 平均依據 | {avg([r['support'] for r in answered if r['support'] is not None])} |",
             f"| 依據 < 0.5 | {sum(1 for r in answered if r['support'] is not None and r['support'] < 0.5)} |",
             f"| 平均送 LLM token | {avg([r['tokens'] for r in answered if r['tokens']])} |",
             f"| 平均秒數 | {avg([r['seconds'] for r in rows])} |", "",
             "| 題目 | 結果 | 依據 | token | 秒 | 策略 | 反問 |", "|---|---|---|---|---|---|---|"]
    for r in rows:
        res = r["status"] if r["status"] != "ANSWERED" else ("✓" if r.get("correct") else
                                                              f"✗ {r['points']}/{r['total']}" if r["total"] else "—")
        lines.append(f"| {r['q'][:30]} | {res} | {r.get('support')} | {r.get('tokens')} | {r.get('seconds')} | "
                     f"{r.get('strategy')} | {','.join(r['asked']) or '—'}"
                     f"{'' if r['expectClarify'] is None else '（預期 ' + (','.join(r['expectClarify']) or '無') + '）'} |")
    with open("logs/query-eval.md", "a", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")
    print("已附加到 logs/query-eval.md")


if __name__ == "__main__":
    main(sys.argv[1:])
