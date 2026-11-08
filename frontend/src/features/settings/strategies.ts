/**
 * 檢索策略（設定 retrieval.strategies）與問題類型對應（query.strategy-by-type）的純邏輯：
 * 解析、改欄位、新增／複製／刪除、序列化。改欄位時保留表單不認得的欄位，避免存檔時默默丟掉。
 * 欄位名稱須與後端 StoreQueryAgentPorts.strategy 讀的一致。
 */

/** 一個策略：已知欄位之外可能有其他欄位（原樣保留）。 */
export type Strategy = Record<string, unknown>
/** 策略名稱 → 策略（保留原本順序）。 */
export type Strategies = Record<string, Strategy>

/** 篩選方式（RetrievalOptions.Filter）。 */
export const FILTERS = [
  { value: 'RERANK_JEV', label: '重排＋Jev 判斷' },
  { value: 'RERANK', label: '只用重排分數' },
  { value: 'JEV', label: '每塊由 Jev 判斷' },
  { value: 'NONE', label: '不篩選' },
] as const

/** 擴展層級（RetrievalOptions.Expansion）。 */
export const EXPANSIONS = [
  { value: 'CHUNK', label: '只給命中的區塊' },
  { value: 'SECTION', label: '整個章節' },
  { value: 'SUMMARY', label: '章節與文件摘要' },
  { value: 'DOCUMENT', label: '整份文件' },
  { value: 'AUTO', label: '由 Jev 判斷' },
] as const

/** 數字欄位：名稱、說明、範圍；留空＝用「RAG 檢索」的預設。 */
export const NUMBER_FIELDS = [
  { key: 'rerankKeep', label: '重排後保留幾塊', min: 1, max: 200, int: true },
  { key: 'maxCandidates', label: '候選區塊上限', min: 1, max: 1000, int: true },
  { key: 'tokenBudget', label: '內容 token 上限', min: 100, max: 500000, int: true },
  { key: 'perDocument', label: '每份文件最多幾塊', min: 1, max: 100, int: true },
  { key: 'multiDocThreshold', label: '幾份文件以上算跨文件', min: 1, max: 100, int: true },
] as const

/** 問題類型（Jev 判斷）。 */
export const QUESTION_TYPES = [
  { value: 'FACT', label: '單一事實', hint: '查某個數字或事實' },
  { value: 'SECTION', label: '章節說明', hint: '某一章節在講什麼' },
  { value: 'TREND', label: '跨文件趨勢', hint: '比較多個年度、地區' },
  { value: 'FULL', label: '全文', hint: '需要讀整份文件' },
] as const

/** 解析 JSON；不是物件時丟錯。 */
export function parseStrategies(json: string): Strategies {
  const v = JSON.parse(json) as unknown
  if (!v || typeof v !== 'object' || Array.isArray(v)) throw new Error('檢索策略必須是物件')
  return v as Strategies
}

/** 解析問題類型對應。 */
export function parseByType(json: string): Record<string, string> {
  try {
    const v = JSON.parse(json) as unknown
    return v && typeof v === 'object' && !Array.isArray(v) ? (v as Record<string, string>) : {}
  } catch {
    return {}
  }
}

/** 設定某策略的欄位；value 為 undefined 或空字串時刪除該欄位（改用預設）。其他欄位、其他策略不動。 */
export function setField(all: Strategies, name: string, field: string, value: unknown): Strategies {
  const next: Strategy = { ...all[name] }
  if (value === undefined || value === '') delete next[field]
  else next[field] = value
  return { ...all, [name]: next }
}

/** 複製策略為新名稱（名稱已存在時丟錯）。 */
export function copyStrategy(all: Strategies, from: string, to: string): Strategies {
  if (!/^[a-z][a-z0-9-]*$/.test(to)) throw new Error('名稱只能用小寫英文、數字與 -，且以英文開頭')
  if (to in all) throw new Error(`已有名為 ${to} 的策略`)
  const base = from in all ? { ...all[from] } : { label: to, filter: 'RERANK_JEV', expansion: 'CHUNK' }
  return { ...all, [to]: { ...base, label: from in all ? `${String(all[from].label ?? from)}（複本）` : to } }
}

/** 刪除策略；仍被問題類型使用時丟錯。 */
export function removeStrategy(all: Strategies, name: string, byType: Record<string, string>): Strategies {
  const used = usedBy(byType, name)
  if (used.length) throw new Error(`「${name}」仍被問題類型 ${used.join('、')} 使用`)
  const next = { ...all }
  delete next[name]
  return next
}

/** 哪些問題類型用到這個策略。 */
export function usedBy(byType: Record<string, string>, name: string): string[] {
  return Object.entries(byType)
    .filter(([, v]) => v === name)
    .map(([k]) => k)
}

/** 序列化成存檔用的 JSON（縮排 2）。 */
export const serialize = (v: unknown) => JSON.stringify(v, null, 2)
