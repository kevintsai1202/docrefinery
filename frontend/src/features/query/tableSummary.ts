/**
 * 表格重點（來源種類 TABLE_SUMMARY）的內容是 JSON：每一欄的合計與各分組（性別、年齡…）的最高、最低。
 * 這裡轉成畫面好讀的字串；不是這個格式回 null（照原本方式顯示文字）。
 */

interface Point {
  label: string
  value: number
}

/** 可讀的表格重點。 */
export interface TableSummaryView {
  title: string
  size: string
  columns: { label: string; total: string | null; groups: { group: string; max: string; min: string; count: number }[] }[]
}

const fmt = (p: Point | undefined, unit: string | undefined) => (p ? `${p.label} ${p.value.toLocaleString()}${unit ?? ''}` : '—')

export function parseTableSummary(text: string): TableSummaryView | null {
  let j: {
    title?: string; rows?: number; cols?: number; unit?: string
    columns?: { label: string; unit?: string; total?: Point; groups?: { group?: string; max?: Point; min?: Point; count?: number }[] }[]
  }
  try {
    j = JSON.parse(text)
  } catch {
    return null
  }
  if (!j || !Array.isArray(j.columns)) return null
  return {
    title: j.title ?? '表格重點',
    size: `${j.rows ?? '?'} 列 × ${j.cols ?? '?'} 欄`,
    columns: j.columns.map((c) => ({
      label: c.label,
      total: c.total ? fmt(c.total, c.unit ?? j.unit) : null,
      groups: (c.groups ?? []).map((g) => ({
        group: g.group ?? '整體',
        max: fmt(g.max, c.unit ?? j.unit),
        min: fmt(g.min, c.unit ?? j.unit),
        count: g.count ?? 0,
      })),
    })),
  }
}
