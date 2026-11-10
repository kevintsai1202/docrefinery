import type { LiveItem } from '@/components/pipeline/LiveList'
import type { StageSample, TimelineStage } from '@/lib/admin'
import { stageDetail } from './stages'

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
 * 步驟旁白：把一個階段拆成幾句白話，說明實際做了哪些處理，句子裡帶這份文件的真實數量。
 * 只講有發生的事：沒有重寫、沒有待審、沒有無效數值時，不出現對應的句子。
 */
export function docNarration(s: TimelineStage): string[] {
  const n = (k: string) => Number(s.counts?.[k] ?? 0)
  const lines: (string | false)[] = (() => {
    switch (s.stage) {
      case 'upload':
        return [
          `收到檔案${s.counts?.file ? `「${String(s.counts.file)}」` : ''}`,
          '計算內容的 SHA-256 指紋，同一份檔案不重複處理',
          '原始檔存進物件儲存，排入解析佇列',
        ]
      case 'parse':
        return [
          '原始檔送進本機的 docling 解析引擎（不經雲端解析服務）',
          `逐頁辨識版面：${n('pagesDone')}/${n('totalPages')} 頁`,
          '標出每個文字、表格、圖片區塊的頁碼與座標',
          '圖檔另存物件儲存，整份轉成統一的文件格式',
          n('attempts') > 1 && `這是第 ${n('attempts')} 次嘗試（上限 ${n('maxAttempts')} 次）`,
        ]
      case 'index':
        return [
          '依標題階層還原章節結構',
          `沿章節邊界切開，共 ${n('chunks')} 個區塊`,
          '每個區塊轉成 1024 維向量',
          '向量與原文一起寫入向量資料庫，保留頁碼可回溯',
        ]
      case 'digest':
        return [
          `LLM 為每個章節寫摘要，共 ${n('sections')} 個章節`,
          'Jev 檢查摘要的每一句有沒有原文依據',
          n('rewritten') > 0 && `依據不足的重寫，共 ${n('rewritten')} 段`,
          n('review') > 0 && `重寫後仍不足的 ${n('review')} 段列入待審`,
          '把章節摘要合成整份文件的摘要',
        ]
      case 'classify':
        return [
          '讀取專案的議題清單',
          `逐塊判斷屬於哪個議題，已歸類 ${n('chunks')} 塊`,
          n('review') > 0 ? `信心不足的 ${n('review')} 塊送人工覆核` : '信心不足的會送人工覆核',
        ]
      case 'summary':
        return [
          '把同一個議題的區塊集中在一起',
          `LLM 依議題寫摘要，共 ${n('summaries')} 篇`,
          '記下每篇摘要用到的區塊，之後可以回溯',
        ]
      case 'table':
        return [
          `找出表格並判斷表頭列與標籤欄，共 ${n('tables')} 張`,
          '逐格拆成事實：指標、期間、單位、數值',
          `數值與單位正規化後寫入資料庫，共 ${n('facts')} 筆`,
          n('invalid') > 0 ? `檢驗格式與加總，${n('invalid')} 筆無效` : '檢驗格式與加總',
          n('review') > 0 && `有疑慮的 ${n('review')} 張表列入待審`,
        ]
      case 'align':
        return [
          '比對專案定義的表格種類',
          `把表格歸到相同種類，已歸類 ${n('categorized')} 張`,
          `列欄標籤對齊標準維度，${n('factsWithDimensions')} 筆數值有維度`,
          n('summaries') > 0 && `為 ${n('summaries')} 張表寫出重點`,
        ]
      default:
        return []
    }
  })()
  return lines.filter((x): x is string => Boolean(x))
}

/** 各階段的輸入來自哪個階段（實際資料流向，不是畫面上的前一格：表格入庫吃的是解析結果）。 */
const DOC_SOURCE: Record<string, string> = {
  parse: 'upload', index: 'parse', digest: 'index', classify: 'index', summary: 'classify', table: 'parse', align: 'table',
}

/**
 * 承接來源的一行字：這個階段的輸入來自哪個階段的什麼成果，例如「解析：10/10 頁」。
 * 沒有來源（上傳）或來源還沒完成時為 undefined。
 */
export function docSource(stages: TimelineStage[], stage: string): string | undefined {
  const src = stages.find((s) => s.stage === DOC_SOURCE[stage])
  if (!src || src.status !== 'DONE') return undefined
  const what = src.stage === 'upload' ? String(src.counts?.file ?? '原始檔') : stageDetail(src)
  return what ? `${src.label}：${what}` : src.label
}

/** 各階段實際資料清單的名稱。 */
export const DOC_LIST_LABEL: Record<string, string> = {
  upload: '原始檔', index: '最新切出的區塊', digest: '最新寫好的章節摘要', classify: '最新歸類的區塊',
  summary: '最新寫好的議題摘要', table: '最新入庫的表格', align: '最新歸類的表格',
}

/** 清單總數用哪個數量。 */
const TOTAL_COUNT: Record<string, string> = {
  index: 'chunks', digest: 'sections', classify: 'chunks', summary: 'summaries', table: 'tables', align: 'categorized',
}

/** 這個階段的總筆數（清單只列最新幾筆時，用來說明「共 N 筆」）；沒有對應數量的階段為 undefined。 */
export function docTotal(s: TimelineStage): number | undefined {
  const key = TOTAL_COUNT[s.stage]
  return key ? Number(s.counts?.[key] ?? 0) : undefined
}

/**
 * 階段的實際資料清單：上傳是檔名，其餘是後端回傳的最新幾筆樣本（章節標題、議題、表格名稱…）。
 * 只有執行中或完成的階段才列；id 由內容組成（重複的加序號），輪詢更新時只有新出現的項目做進場動畫。
 */
export function docItems(s: TimelineStage, samples: Record<string, StageSample[]> | undefined): LiveItem[] {
  if (s.status !== 'RUNNING' && s.status !== 'DONE') return []
  if (s.stage === 'upload') return s.counts?.file ? [{ id: 'file', title: String(s.counts.file), sub: '原始檔已存入物件儲存' }] : []
  const seen = new Map<string, number>()
  return (samples?.[s.stage] ?? []).map((x) => {
    const base = `${x.title}|${x.sub}`
    const k = seen.get(base) ?? 0
    seen.set(base, k + 1)
    return { id: k ? `${base}#${k}` : base, title: x.title, sub: x.sub || undefined }
  })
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
