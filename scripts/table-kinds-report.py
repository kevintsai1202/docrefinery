"""表格種類盤點：依表格類型（table_type）統計張數與事實數，列出事實很少（多為文字型表格）的表，寫入 logs/table-kinds.md。

用法（PowerShell 7，專案根目錄；本機 docker 的 docrefinery-postgres-1 需執行中）：
    python scripts/table-kinds-report.py
"""
import json
import subprocess


def query(sql):
    """以 psql 查詢 JSON 列，回傳 dict 清單（UTF-8）。"""
    out = subprocess.run(["docker", "exec", "docrefinery-postgres-1", "psql", "-U", "docrefinery", "-d", "docrefinery",
                          "-tAc", f"SELECT row_to_json(q)::text FROM ({sql}) q"], capture_output=True, check=True)
    return [json.loads(l) for l in out.stdout.decode("utf-8").splitlines() if l.strip()]


def main():
    lines = ["# 表格種類盤點\n", "## 依表格類型\n", "| 類型 | 張數 | 事實（數值格）合計 | 平均每張 | 事實 ≤ 3 的表 |", "|---|---|---|---|---|"]
    for r in query("""SELECT coalesce(table_type,'(未分類)') t, count(*) n, sum(fact_count) f, round(avg(fact_count)) a,
            count(*) FILTER (WHERE fact_count <= 3) few FROM doc_table GROUP BY 1 ORDER BY 2 DESC"""):
        lines.append(f"| {r['t']} | {r['n']} | {r['f']} | {r['a']} | {r['few']} |")
    lines += ["", "## 事實很少的表（多為文字型：比較表、說明表）\n", "| 文件 | 頁 | 類型 | 標題 | 事實 | 無效 |", "|---|---|---|---|---|---|"]
    for r in query("""SELECT d.source_name s, x.page_no p, x.table_type t, left(coalesce(x.title,''),60) ti, x.fact_count f,
            x.invalid_count i FROM doc_table x JOIN document d ON d.id = x.document_id
            WHERE x.fact_count <= 3 ORDER BY d.source_name, x.page_no LIMIT 60"""):
        lines.append(f"| {r['s']} | {r['p']} | {r['t']} | {r['ti']} | {r['f']} | {r['i']} |")
    with open("logs/table-kinds.md", "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")
    print("已輸出 logs/table-kinds.md")


if __name__ == "__main__":
    main()
