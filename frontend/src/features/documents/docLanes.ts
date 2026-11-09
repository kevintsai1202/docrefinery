import type { TimelineStage } from '@/lib/admin'

/** 文件處理各階段的白話說明：讓使用者看懂資料在這一步被怎麼處理。 */
export const DOC_CAPTION: Record<string, string> = {
  upload: 'PDF 存進物件儲存，計算雜湊避免重複處理',
  parse: '解析引擎逐頁辨識文字、表格、圖片與版面位置',
  index: '依章節結構切成區塊，每塊轉成向量存入向量資料庫',
  digest: 'LLM 為每個章節寫摘要，並檢驗摘要是否忠於原文',
  classify: '把每個區塊歸到專案議題，信心不足的送人工覆核',
  summary: '彙整同一議題的內容，寫成議題摘要',
  table: '表格拆成一筆筆事實（指標、年度、地區、數值）寫入資料庫，並檢驗加總',
  align: '把不同文件的表格歸到相同種類，讓跨文件的數字可以比較',
}

/** 每階段用哪個數量畫小方塊。 */
const TOKEN_COUNT: Record<string, string> = {
  parse: 'totalPages', index: 'chunks', digest: 'sections', classify: 'chunks', summary: 'summaries', table: 'facts', align: 'categorized',
}

/** 小方塊上限（再多畫面放不下，改顯示「+N」）。 */
const MAX_TOKENS = 24

/**
 * 階段的小方塊：total＝要畫幾格、filled＝已處理幾格、more＝超過上限沒畫出的數量。
 * 解析中依已解析頁數填滿；其餘完成時全滿、執行中填一半表示進行中、排隊時不畫。
 */
export function docTokens(s: TimelineStage): { total: number; filled: number; more: number } {
  const key = TOKEN_COUNT[s.stage]
  const n = key ? Number(s.counts?.[key] ?? 0) : s.status === 'DONE' ? 1 : 0
  const total = Math.min(n, MAX_TOKENS)
  const more = Math.max(0, n - MAX_TOKENS)
  if (s.stage === 'parse' && s.status === 'RUNNING') {
    return { total, filled: Math.min(total, Number(s.counts?.pagesDone ?? 0)), more }
  }
  const filled = s.status === 'DONE' ? total : s.status === 'RUNNING' ? Math.ceil(total / 2) : 0
  return { total, filled, more }
}

/**
 * 重播：還原成「做到第 k 階段」的時間軸。前 k-1 階段維持原狀態（完成或略過），
 * 第 k 階段執行中（原本略過的維持略過），之後排隊。k 超過階段數回傳原時間軸。
 */
export function replayTimeline(stages: TimelineStage[], k: number): TimelineStage[] {
  if (k > stages.length) return stages
  return stages.map((s, i) => {
    if (i < k - 1) return s
    if (i === k - 1) return s.status === 'SKIPPED' ? s : { ...s, status: 'RUNNING' }
    return { ...s, status: 'QUEUED' }
  })
}

/** 文件處理動畫是否收成完成列：沒有進行中的階段、沒在重播、使用者沒點某一關。 */
export function docCollapsed(s: { active: boolean; replaying: boolean; userPicked: boolean; holding?: boolean }): boolean {
  // holding：剛處理完的停留期（至少 2 秒）
  return !s.active && !s.replaying && !s.userPicked && !s.holding
}
