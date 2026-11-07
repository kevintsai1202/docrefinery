"""表格資料查詢 API 煙霧測試：catalog → 依維度查事實 → 依期間與性別彙總 → 取來源，結果寫入 logs/data-query-smoke.json。

用法（PowerShell 7，專案根目錄，應用程式需在 8090 執行）：
    python scripts/data-query-smoke.py <專案 id>
"""
import json
import sys
import urllib.request

BASE = "http://localhost:8090/api/v1/projects/"


def call(method, path, body=None):
    """呼叫 API，回傳 JSON；中文以 UTF-8 送出。"""
    data = None if body is None else json.dumps(body, ensure_ascii=False).encode("utf-8")
    req = urllib.request.Request(BASE + path, data=data, method=method,
                                 headers={"Content-Type": "application/json; charset=utf-8"})
    with urllib.request.urlopen(req) as r:
        return json.loads(r.read().decode("utf-8"))


def main(project):
    out = {}
    catalog = call("GET", f"{project}/data/catalog")
    out["catalog_categories"] = catalog["categories"]
    out["catalog_dimensions"] = {d["code"]: list(d["values"].items())[:8] for d in catalog["dimensions"]}
    # 女性的勞動力參與率（人力運用）
    q1 = call("POST", f"{project}/data/query", {"category": "manpower", "dimensions": {"sex": ["女"]},
                                                "labelContains": "參與率", "limit": 10})
    out["q1_female_atypical"] = q1
    # 人力運用依期間、性別合計（標準單位分開）
    q2 = call("POST", f"{project}/data/query", {"category": "manpower", "dimensions": {"sex": []},
                                                "periodFrom": "2020", "groupBy": ["period", "sex"], "limit": 20})
    out["q2_by_period_sex"] = q2
    # 各職業的筆數（薪資與職類）
    q3 = call("POST", f"{project}/data/query", {"category": "wage", "groupBy": ["occupation"], "aggregate": "AVG"})
    out["q3_wage_by_occupation"] = q3
    if q1["facts"]:
        out["source"] = call("GET", f"{project}/data/facts/{q1['facts'][0]['factId']}/source")
    with open("logs/data-query-smoke.json", "w", encoding="utf-8") as f:
        json.dump(out, f, ensure_ascii=False, indent=1)
    # 摘要（給人看）
    lines = [f"Q1 {f['sourceName']} p{f['pageNo']} {f['indicator']} {f['dimensions']} {f['period']} = {f['value']} {f['unit']}"
             for f in q1["facts"][:5]]
    lines += [f"Q2 {g['keys']} {g['indicator']} = {g['value']} {g['stdUnit']}（{g['count']} 格）" for g in q2["groups"][:8]]
    lines += [f"Q3 {g['keys']} {g['indicator']} 平均 {g['value']} {g['stdUnit']}" for g in q3["groups"][:6]]
    if "source" in out:
        s = out["source"]
        lines.append(f"來源 {s['source_name']} p{s['page_no']} {s['title']}｜{s['row_label']} × {s['col_label']}｜原始 {s['raw']}｜{s['viewerUrl']}")
    with open("logs/data-query-smoke.txt", "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")
    print("已輸出 logs/data-query-smoke.json、.txt")


if __name__ == "__main__":
    main(sys.argv[1])
