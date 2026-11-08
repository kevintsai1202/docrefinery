import type { Chunk, DocTable } from '@/lib/admin'

/** 比對用：去空白、全形括號轉半形。 */
const norm = (s: string) => s.replace(/\s+/g, '').replace(/（/g, '(').replace(/）/g, ')')

/**
 * 切塊對應的表格：
 * 1. 切塊的區塊 id 含表格的區塊 id，且表格頁碼在切塊頁碼範圍內（區塊 id 依解析批次編號，不同頁可能重複，所以要看頁碼）。
 * 2. 沒有直接對應時，看切塊的標題路徑是否就是同頁某個表格的標題（例如表格下方的附註切塊，標題是「表2 …」）。
 */
export function tablesForChunk(chunk: Chunk, tables: DocTable[]): DocTable[] {
  const inPages = (t: DocTable) => t.pageNo >= chunk.pageFrom && t.pageNo <= chunk.pageTo
  const direct = tables.filter((t) => t.blockId && chunk.blockIds.includes(t.blockId) && inPages(t))
  if (direct.length) return direct
  const headings = chunk.headingPath.map(norm).filter(Boolean)
  return tables.filter((t) => inPages(t) && t.title && headings.some((h) => h === norm(t.title!) || h.startsWith(norm(t.title!))))
}

/**
 * 整理表格格子：拿掉全空的列與欄；跨欄儲存格展開後同一列會重複同樣文字，只留第一格（其餘留白），
 * 避免窄欄位裡同一段長標題重複好幾次。
 */
export function tidyGrid(grid: string[][]): string[][] {
  const rows = grid.filter((r) => r.some((c) => c?.trim()))
  if (!rows.length) return []
  const cols = rows[0].map((_, j) => j).filter((j) => rows.some((r) => r[j]?.trim()))
  return rows.map((r) => {
    const cells = cols.map((j) => (r[j] ?? '').trim())
    return cells.map((c, i) => (i > 0 && c && c === cells[i - 1] && !/^[-\d.,%() ]+$/.test(c) ? '' : c))
  })
}
