"""表格切塊只放說明＋命中改走查詢的煙霧測試：檢索幾個統計問題，列出命中的表格切塊內容、對應資料表與查詢指引，
摘要寫入 logs/table-search-smoke.txt。

用法（PowerShell 7，專案根目錄，應用程式需在 8090 執行、已重建索引）：
    python scripts/table-search-smoke.py <專案 id>
"""
import json
import sys
import urllib.parse
import urllib.request

QUESTIONS = ["非典型工作者人數", "勞動力參與率", "平均每戶可支配所得"]


def main(project):
    lines = []
    for q in QUESTIONS:
        url = "http://localhost:8090/api/v1/search?" + urllib.parse.urlencode({"q": q, "projectId": project, "k": 5})
        with urllib.request.urlopen(url) as r:
            hits = json.loads(r.read().decode("utf-8"))
        lines.append(f"問題：{q}（{len(hits)} 筆）")
        for h in hits:
            if h["kind"] != "TABLE":
                lines.append(f"    [{h['kind']}] {h['sourceName']} p{h['pageFrom']}")
                continue
            content = h["content"].replace("\n", "｜")
            lines.append(f"    [TABLE] {h['sourceName']} p{h['pageFrom']}：{content[:160]}")
            for t in h["tables"]:
                lines.append(f"        資料表 {t['title']}｜種類 {t['tableType']}｜事實 {t['factCount']}")
            lines.append(f"        查詢指引：{h['dataQuery']}")
    with open("logs/table-search-smoke.txt", "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")
    print("已輸出 logs/table-search-smoke.txt")


if __name__ == "__main__":
    main(sys.argv[1])
