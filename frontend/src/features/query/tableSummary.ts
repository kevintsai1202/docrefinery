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
  /** 原文被截斷，只顯示得到的前幾欄 */
  truncated: boolean
  columns: { label: string; total: string | null; groups: { group: string; max: string; min: string; count: number }[] }[]
}

const fmt = (p: Point | undefined, unit: string | undefined) => (p ? `${p.label} ${p.value.toLocaleString()}${unit ?? ''}` : '—')

/** 表格重點 JSON 的結構（只列畫面用到的欄位）。 */
interface Summary {
  title?: string; rows?: number; cols?: number; unit?: string
  columns?: { label: string; unit?: string; total?: Point; groups?: { group?: string; max?: Point; min?: Point; count?: number }[] }[]
}

export function parseTableSummary(text: string): TableSummaryView | null {
  let j: Summary
  let truncated = false
  try {
    j = JSON.parse(text)
  } catch {
    const salvaged = salvage(text)
    if (!salvaged) return null
    j = salvaged
    truncated = true
  }
  if (!j || !Array.isArray(j.columns)) return null
  return {
    truncated,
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

/**
 * 救回被截斷的表格重點：查詢結果的來源文字有長度上限（後端 QueryModels.MAX_TEXT），長表的 JSON 會被切斷。
 * 取出 title／rows／cols／unit，以及 columns 陣列裡完整的元素；連一欄都沒有就回 null。
 */
function salvage(text: string): Summary | null {
  const start = text.indexOf('"columns"')
  const open = start < 0 ? -1 : text.indexOf('[', start)
  if (open < 0) return null
  const columns: NonNullable<Summary['columns']> = []
  let depth = 0
  let from = -1
  let inStr = false
  for (let i = open + 1; i < text.length; i++) {
    const ch = text[i]
    if (inStr) {
      if (ch === '\\') i++
      else if (ch === '"') inStr = false
      continue
    }
    if (ch === '"') inStr = true
    else if (ch === '{' || ch === '[') {
      if (depth === 0) from = i
      depth++
    } else if (ch === '}' || ch === ']') {
      if (depth === 0) break // columns 陣列結束
      depth--
      if (depth === 0 && from >= 0) {
        try {
          columns.push(JSON.parse(text.slice(from, i + 1)))
        } catch {
          return null
        }
      }
    }
  }
  if (columns.length === 0) return null
  const str = (k: string) => text.match(new RegExp(`"${k}"\\s*:\\s*"([^"]*)"`))?.[1]
  const num = (k: string) => {
    const m = text.match(new RegExp(`"${k}"\\s*:\\s*(\\d+)`))
    return m ? Number(m[1]) : undefined
  }
  return { title: str('title'), unit: str('unit'), rows: num('rows'), cols: num('cols'), columns }
}
