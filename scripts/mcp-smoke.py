"""MCP 煙霧測試：以 Streamable HTTP 連 /mcp，模擬外部 AI 依序呼叫工具
（initialize → tools/list → list_projects → list_project_catalog → resolve_indicators → query_table_facts →
get_fact_source → search_document_chunks），摘要寫入 logs/mcp-smoke.txt。

用法（PowerShell 7，專案根目錄，應用程式需在 8090 執行）：
    python scripts/mcp-smoke.py <專案 id> "<問題>"
"""
import json
import sys
import urllib.request

URL = "http://localhost:8090/mcp"
session = {"id": None, "seq": 0}


def rpc(method, params=None, notify=False):
    """送一個 JSON-RPC 請求；回應可能是 JSON 或 SSE（取最後一個 data 行）。"""
    body = {"jsonrpc": "2.0", "method": method}
    if params is not None:
        body["params"] = params
    if not notify:
        session["seq"] += 1
        body["id"] = session["seq"]
    headers = {"Content-Type": "application/json", "Accept": "application/json, text/event-stream"}
    if session["id"]:
        headers["Mcp-Session-Id"] = session["id"]
    req = urllib.request.Request(URL, data=json.dumps(body, ensure_ascii=False).encode("utf-8"), headers=headers,
                                 method="POST")
    with urllib.request.urlopen(req) as r:
        sid = r.headers.get("Mcp-Session-Id")
        if sid:
            session["id"] = sid
        text = r.read().decode("utf-8")
    if notify or not text.strip():
        return None
    if text.lstrip().startswith("{"):
        return json.loads(text)
    data = [line[5:].strip() for line in text.splitlines() if line.startswith("data:")]
    return json.loads(data[-1]) if data else None


def call(name, args):
    """呼叫工具，回傳解析後的內容（文字內容為 JSON 時解析）。"""
    r = rpc("tools/call", {"name": name, "arguments": args})
    if "error" in r:
        return {"error": r["error"]}
    result = r["result"]
    if result.get("isError"):
        return {"toolError": result["content"][0].get("text")}
    if result.get("structuredContent") is not None:
        return result["structuredContent"]
    text = result["content"][0].get("text", "")
    try:
        return json.loads(text)
    except ValueError:
        return text


def main(project, question):
    lines = []
    init = rpc("initialize", {"protocolVersion": "2025-06-18", "capabilities": {},
                              "clientInfo": {"name": "docrefinery-smoke", "version": "1"}})
    lines.append(f"伺服器：{init['result']['serverInfo']}")
    rpc("notifications/initialized", notify=True)
    tools = rpc("tools/list", {})["result"]["tools"]
    lines.append("工具：" + "、".join(t["name"] for t in tools))
    projects = call("list_projects", {})
    lines.append(f"list_projects：{len(projects) if isinstance(projects, list) else projects} 個專案")
    catalog = call("list_project_catalog", {"projectId": project})
    lines.append("catalog 種類：" + "、".join(f"{c['name']}({c['facts']})" for c in catalog["categories"]))
    res = call("resolve_indicators", {"projectId": project, "question": question})
    lines.append(f"resolve_indicators：{'自動採用' if res['autoSelected'] else '請選擇'}（{res['reason']}）")
    for s in res["ranked"][:3]:
        lines.append(f"    {s['score']:.2f} {s['candidate']['indicator']}｜{s['candidate']['title']}")
    pick = (res["chosen"] or res["ranked"][0])["candidate"]["indicator"]
    q = call("query_table_facts", {"projectId": project, "indicators": [pick], "limit": 5})
    lines.append(f"query_table_facts（指標 {pick}）：{len(q['facts'])} 筆")
    for f in q["facts"][:3]:
        lines.append(f"    {f['sourceName']} p{f['pageNo']} {f['dimensions']} {f['period']} = {f['value']} {f['unit']}")
    if q["facts"]:
        src = call("get_fact_source", {"projectId": project, "factId": q["facts"][0]["factId"]})
        lines.append(f"get_fact_source：{src['source_name']} 第 {src['page_no']} 頁 {src['title']}｜原始 {src['raw']}")
    hits = call("search_document_chunks", {"query": question, "projectId": project, "k": 3})
    if isinstance(hits, list):
        lines.append(f"search_document_chunks：{len(hits)} 筆，種類 " + "、".join(h["kind"] for h in hits))
    else:
        lines.append(f"search_document_chunks：{hits}")
    with open("logs/mcp-smoke.txt", "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")
    print("已輸出 logs/mcp-smoke.txt")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
