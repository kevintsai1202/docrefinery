"""RAG 檢索煙霧測試：對同一題以不同篩選方式呼叫 /retrieve，列出每一步的數量、token 與耗時，寫入 logs/retrieve-smoke.md。

用法（PowerShell 7，專案根目錄；應用程式需在 8090 執行）：
    python scripts/retrieve-smoke.py <專案 id> "<問題>" [JEV,RERANK_JEV,RERANK,NONE]
"""
import json
import sys
import time
import urllib.request


def retrieve(project, body):
    req = urllib.request.Request(f"http://localhost:8090/api/v1/projects/{project}/retrieve",
                                 data=json.dumps(body, ensure_ascii=False).encode("utf-8"),
                                 headers={"Content-Type": "application/json"}, method="POST")
    start = time.time()
    try:
        with urllib.request.urlopen(req, timeout=600) as r:
            return json.loads(r.read().decode("utf-8")), time.time() - start
    except urllib.error.HTTPError as e:
        return {"error": e.read().decode("utf-8")}, time.time() - start


def main(project, question, filters):
    lines = [f"# 檢索煙霧測試\n\n問題：{question}\n"]
    for f in filters:
        r, secs = retrieve(project, {"question": question, "filter": f})
        lines.append(f"## {f}（{secs:.1f} 秒）\n")
        if "error" in r:
            lines.append(f"錯誤：{r['error'][:300]}\n")
            continue
        lines.append(f"關鍵字：{'、'.join(r['keywords'])}；擴展：{r['expansion']}；送 LLM 約 {r['totalTokens']} token\n")
        lines.append("| 步驟 | 進 | 出 | token | 毫秒 | 說明 |\n|---|---|---|---|---|---|")
        for t in r["trace"]:
            lines.append(f"| {t['step']} | {t['in']} | {t['out']} | {t['tokens']} | {t['millis']} | {t['note'][:80]} |")
        lines.append("\n留下的段落（前 5）：")
        for h in r["hits"][:5]:
            c = h["candidate"]
            lines.append(f"- {c['sourceName']} p{c['pageFrom']} {'/'.join(c['tracks'])} 向量 {c['vectorScore']} "
                         f"重排 {h['rerankScore']} Jev {h['jevScore']}｜{c['content'][:60].replace(chr(10), ' ')}")
        lines.append("")
    with open("logs/retrieve-smoke.md", "w", encoding="utf-8") as fh:
        fh.write("\n".join(lines) + "\n")
    print("已輸出 logs/retrieve-smoke.md")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2], (sys.argv[3] if len(sys.argv) > 3 else "JEV,RERANK_JEV,RERANK").split(","))
