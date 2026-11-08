"""RAG 檢索評測（階段 3）：以標準題（scripts/retrieval-gold.json）比較篩選方式與門檻，寫入 logs/retrieval-eval.md。

指標（每題取送 LLM 的內容判斷）：
- 找回率：標準答案的每個要點（任一寫法）都出現在送 LLM 的內容中，才算該題答到；另列要點層級的找回率。
- 精確度：留下的段落中，來自正確文件的比例。
- 送 LLM token、留下段落數、Jev 呼叫數（trace 中送 Jev 的筆數）、重排筆數、耗時。
擴展固定為 CHUNK，只比較篩選；Jev 與 LLM 抽詞有結果快取，第二次起耗時會偏低，比較成本請看呼叫數。

用法（PowerShell 7，專案根目錄；應用程式需在 8090 執行）：
    python scripts/retrieval-eval.py <專案 id> [變體清單，預設全部]
"""
import json
import sys
import time
import urllib.error
import urllib.request

VARIANTS = {
    "NONE": {"filter": "NONE"},
    "RERANK@0.3": {"filter": "RERANK", "rerankThreshold": 0.3},
    "RERANK@0.5": {"filter": "RERANK", "rerankThreshold": 0.5},
    "JEV@0.3": {"filter": "JEV", "jevThreshold": 0.3},
    "JEV@0.5": {"filter": "JEV", "jevThreshold": 0.5},
    "JEV@0.7": {"filter": "JEV", "jevThreshold": 0.7},
    "RERANK_JEV@0.5(30)": {"filter": "RERANK_JEV", "rerankThreshold": 0.3, "rerankKeep": 30, "jevThreshold": 0.5},
    "RERANK_JEV@0.5(15)": {"filter": "RERANK_JEV", "rerankThreshold": 0.3, "rerankKeep": 15, "jevThreshold": 0.5},
    "RERANK_JEV@0.3(15)": {"filter": "RERANK_JEV", "rerankThreshold": 0.3, "rerankKeep": 15, "jevThreshold": 0.3},
    "RERANK_JEV@0.3(30)": {"filter": "RERANK_JEV", "rerankThreshold": 0.3, "rerankKeep": 30, "jevThreshold": 0.3},
    "RERANK_JEV@0.4(20)": {"filter": "RERANK_JEV", "rerankThreshold": 0.3, "rerankKeep": 20, "jevThreshold": 0.4},
    "預設（設定頁）": {},
}


def norm(s):
    """比對用：去掉空白。"""
    return "".join(s.split())


def retrieve(project, body):
    req = urllib.request.Request(f"http://localhost:8090/api/v1/projects/{project}/retrieve",
                                 data=json.dumps(body, ensure_ascii=False).encode("utf-8"),
                                 headers={"Content-Type": "application/json"}, method="POST")
    start = time.time()
    try:
        with urllib.request.urlopen(req, timeout=900) as r:
            return json.loads(r.read().decode("utf-8")), time.time() - start
    except urllib.error.HTTPError as e:
        return {"error": e.read().decode("utf-8")[:300]}, time.time() - start


def main(project, names):
    gold = json.load(open("scripts/retrieval-gold.json", encoding="utf-8"))
    rows = []
    misses = {}
    for name in names:
        opts = VARIANTS[name]
        full = points = got_points = kept = precise = tokens = jev = rerank = 0
        secs = 0.0
        missed = []
        for g in gold:
            # 「預設」不覆寫任何選項（實際使用者得到的結果）；其他變體固定 CHUNK 與寬預算，只比較篩選
            body = {"question": g["q"]} if not opts else {"question": g["q"], "expansion": "CHUNK", "tokenBudget": 40000, **opts}
            r, s = retrieve(project, body)
            secs += s
            if "error" in r:
                missed.append(f"{g['q']}（錯誤 {r['error'][:80]}）")
                continue
            text = norm("\n".join(c["text"] for c in r["contexts"]))
            hit = [any(norm(a) in text for a in alts) for alts in g["answers"]]
            points += len(hit)
            got_points += sum(hit)
            if all(hit):
                full += 1
            else:
                missed.append(g["q"])
            kept += len(r["hits"])
            precise += sum(1 for h in r["hits"] if h["candidate"]["sourceName"] == g["doc"])
            tokens += r["totalTokens"]
            for t in r["trace"]:
                if t["step"] == "jev":
                    jev += t["in"]
                if t["step"] == "rerank":
                    rerank += t["in"]
        n = len(gold)
        rows.append((name, full / n, got_points / max(1, points), precise / max(1, kept), kept / n, tokens / n,
                     jev / n, rerank / n, secs / n))
        misses[name] = missed
        print(f"{name}: 找回 {full}/{n}", flush=True)
    lines = [f"# RAG 檢索評測（{len(gold)} 題，擴展固定 CHUNK）\n",
             "| 變體 | 整題找回率 | 要點找回率 | 精確度 | 平均留下段落 | 平均送 LLM token | 平均 Jev 呼叫 | 平均重排筆數 | 平均秒數 |",
             "|---|---|---|---|---|---|---|---|---|"]
    for r in rows:
        lines.append(f"| {r[0]} | {r[1]:.0%} | {r[2]:.0%} | {r[3]:.0%} | {r[4]:.1f} | {r[5]:.0f} | {r[6]:.0f} | {r[7]:.0f} | {r[8]:.1f} |")
    for name, m in misses.items():
        if m:
            lines += ["", f"## {name} 沒答到的題目\n"] + [f"- {q}" for q in m]
    with open("logs/retrieval-eval.md", "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")
    print("已輸出 logs/retrieval-eval.md")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2].split(",") if len(sys.argv) > 2 else list(VARIANTS))
